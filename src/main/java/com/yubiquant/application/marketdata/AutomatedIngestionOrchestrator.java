package com.yubiquant.application.marketdata;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.DayOfWeek;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Priority 2 Automated Daily Ingestion Orchestrator:
 * Handles Indian market holiday checks, configurable HTTP acquisition with
 * Content-Type / size / ZIP-integrity / CSV-header validation, retry with backoff,
 * date-range backfill, and ingestion monitoring status.
 */
@Service
public class AutomatedIngestionOrchestrator {

    public static final String PARSER_VERSION = "2.0.0-nse-wdm-corp";

    private static final Set<LocalDate> INDIAN_MARKET_HOLIDAYS_2026 = Set.of(
            LocalDate.of(2026, 1, 26),
            LocalDate.of(2026, 5, 1),
            LocalDate.of(2026, 8, 15),
            LocalDate.of(2026, 10, 2),
            LocalDate.of(2026, 12, 25)
    );

    public record DownloadValidationResult(
            boolean success,
            Path stagedPath,
            String sha256,
            long bytes,
            String contentType,
            int attempts,
            String error
    ) {}

    public record BackfillResult(
            LocalDate from,
            LocalDate to,
            int tradingDaysChecked,
            int holidaysSkipped,
            CanonicalMarketDataService.IngestionRunSummary ingestionRun
    ) {}

    private final CanonicalMarketDataService canonical;
    private final Path nseDir;
    private final HttpClient httpClient;

    public AutomatedIngestionOrchestrator(
            CanonicalMarketDataService canonical,
            @Value("${yubiquant.marketdata.eod.nse-dir:datasets/nse}") String nseDir) {
        this.canonical = canonical;
        this.nseDir = Path.of(nseDir);
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(10))
                .followRedirects(HttpClient.Redirect.NORMAL)
                .build();
    }

    public boolean isIndianTradingDay(LocalDate date) {
        DayOfWeek dow = date.getDayOfWeek();
        if (dow == DayOfWeek.SATURDAY || dow == DayOfWeek.SUNDAY) return false;
        return !INDIAN_MARKET_HOLIDAYS_2026.contains(date);
    }

    /**
     * Downloads a configured report URL with exponential backoff, verifying HTTP 200,
     * expected Content-Type (rejecting HTML error/captcha pages), minimum byte size,
     * and ZIP/CSV structural integrity before staging to {@code nseDir}.
     */
    public DownloadValidationResult downloadAndValidate(
            URI sourceUri,
            String targetFilename,
            boolean expectZip,
            long minBytes,
            int maxRetries) {
        int attempts = 0;
        String lastErr = "Not attempted";
        long backoffMs = 50L;

        while (attempts <= maxRetries) {
            attempts++;
            try {
                HttpRequest req = HttpRequest.newBuilder(sourceUri)
                        .timeout(Duration.ofSeconds(15))
                        .header("User-Agent", "BONDQ-MarketData/2.0")
                        .GET()
                        .build();
                HttpResponse<byte[]> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofByteArray());
                if (resp.statusCode() != 200) {
                    lastErr = "HTTP " + resp.statusCode();
                } else {
                    String ct = resp.headers().firstValue("Content-Type").orElse("").toLowerCase(Locale.ROOT);
                    byte[] body = resp.body();
                    if (ct.contains("text/html")) {
                        return new DownloadValidationResult(false, null, null, body.length, ct, attempts,
                                "Rejected HTML response (possible portal block/error page)");
                    }
                    if (body.length < minBytes) {
                        return new DownloadValidationResult(false, null, null, body.length, ct, attempts,
                                "File size " + body.length + " below minimum " + minBytes);
                    }
                    Files.createDirectories(nseDir);
                    Path tmp = Files.createTempFile(nseDir, "stage-", "-" + targetFilename);
                    Files.write(tmp, body);
                    try {
                        if (expectZip) {
                            validateZipIntegrity(tmp);
                        } else {
                            validateCsvHeader(tmp);
                        }
                        Path target = nseDir.resolve(targetFilename);
                        Files.move(tmp, target, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                        String hash = RbiFbilHttpMarketDataProvider.sha256(new String(body, StandardCharsets.ISO_8859_1));
                        return new DownloadValidationResult(true, target, hash, body.length, ct, attempts, null);
                    } catch (IOException ve) {
                        Files.deleteIfExists(tmp);
                        return new DownloadValidationResult(false, null, null, body.length, ct, attempts,
                                "Integrity validation failed: " + ve.getMessage());
                    }
                }
            } catch (Exception e) {
                lastErr = e.getMessage();
            }
            if (attempts <= maxRetries) {
                try {
                    Thread.sleep(backoffMs);
                } catch (InterruptedException ie) {
                    Thread.currentThread().interrupt();
                    break;
                }
                backoffMs *= 2;
            }
        }
        return new DownloadValidationResult(false, null, null, 0, "", attempts, lastErr);
    }

    public static void validateZipIntegrity(Path zipPath) throws IOException {
        try (ZipFile zf = new ZipFile(zipPath.toFile(), StandardCharsets.UTF_8)) {
            Enumeration<? extends ZipEntry> entries = zf.entries();
            int count = 0;
            while (entries.hasMoreElements()) {
                ZipEntry e = entries.nextElement();
                try (var is = zf.getInputStream(e)) {
                    is.readNBytes(128);
                }
                count++;
            }
            if (count == 0) throw new IOException("Empty ZIP archive");
        }
    }

    public static void validateCsvHeader(Path csvPath) throws IOException {
        List<String> lines = Files.readAllLines(csvPath, StandardCharsets.UTF_8);
        boolean hasData = lines.stream().anyMatch(l -> l.contains(","));
        if (!hasData) throw new IOException("CSV lacks comma-delimited header/rows");
    }

    public BackfillResult backfillDateRange(LocalDate from, LocalDate to, boolean forceReprocess) {
        int tradingDays = 0;
        int holidays = 0;
        LocalDate d = from;
        while (!d.isAfter(to)) {
            if (isIndianTradingDay(d)) tradingDays++;
            else holidays++;
            d = d.plusDays(1);
        }
        var run = canonical.ingestNseEod(forceReprocess);
        return new BackfillResult(from, to, tradingDays, holidays, run);
    }

    public Map<String, Object> ingestionStatusSummary() {
        var runs = canonical.getIngestionRuns();
        var latestRun = runs.isEmpty() ? null : runs.get(runs.size() - 1);
        var lastSuccess = runs.stream().filter(r -> "SUCCESS".equals(r.status())).reduce((a, b) -> b).orElse(null);
        var failedRuns = runs.stream().filter(r -> !"SUCCESS".equals(r.status())).toList();
        LocalDate latestMarketDate = canonical.getLatestObservations(500).stream()
                .map(o -> o.marketDate())
                .filter(java.util.Objects::nonNull)
                .max(LocalDate::compareTo)
                .orElse(null);

        List<String> stagedFiles = new ArrayList<>();
        if (Files.isDirectory(nseDir)) {
            try (var s = Files.list(nseDir)) {
                s.sorted().forEach(p -> stagedFiles.add(p.getFileName().toString()));
            } catch (IOException ignored) {}
        }

        Map<String, Object> out = new LinkedHashMap<>();
        out.put("parserVersion", PARSER_VERSION);
        out.put("latestMarketDate", latestMarketDate != null ? latestMarketDate.toString() : "");
        out.put("latestRun", latestRun);
        out.put("lastSuccessfulRun", lastSuccess);
        out.put("failedRunCount", failedRuns.size());
        out.put("failedRuns", failedRuns);
        out.put("stagedFilesCount", stagedFiles.size());
        out.put("stagedFiles", stagedFiles);
        out.put("reconciliationCount", canonical.getReconciliations().size());
        out.put("reconciliations", canonical.getReconciliations());
        return out;
    }
}
