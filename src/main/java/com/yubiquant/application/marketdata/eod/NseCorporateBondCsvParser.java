package com.yubiquant.application.marketdata.eod;

import com.yubiquant.application.marketdata.RbiFbilHttpMarketDataProvider;
import com.yubiquant.engine.marketdata.CanonicalMarketObservation;
import com.yubiquant.engine.marketdata.DataQualityStatus;
import com.yubiquant.engine.marketdata.DeliveryMode;
import com.yubiquant.engine.marketdata.MarketInstrument;

import java.io.BufferedReader;
import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Parser for genuine NSE Corporate Bond EOD datasets:
 * <ul>
 *   <li>{@code Corporate_bond_report_*.csv} — Negotiated Trade Reporting Platform security master &amp; last trade</li>
 *   <li>{@code cbm_trd*.csv} — Corporate Bond Market daily trades (values in Rs. Lacs converted to Rs. Crores)</li>
 * </ul>
 */
public final class NseCorporateBondCsvParser {

    public static final String PROVIDER_ID = "NSE_CORP_BOND_EOD";
    private static final DateTimeFormatter NSE_DATE = DateTimeFormatter.ofPattern("dd-MMM-yyyy", Locale.ENGLISH);
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final AtomicLong SEQ = new AtomicLong(100_000);

    public record InstrumentSnapshot(
            String isin,
            LocalDate snapshotDate,
            MarketInstrument instrument,
            String sourceFile
    ) {}

    public record ParsedCorpBatch(
            LocalDate reportDate,
            List<MarketInstrument> instruments,
            List<InstrumentSnapshot> snapshots,
            List<CanonicalMarketObservation> observations,
            int rawLinesParsed
    ) {}

    public record ReconciliationSummary(
            UUID reconciliationId,
            String providerId,
            LocalDate fromDate,
            LocalDate toDate,
            int fromCount,
            int toCount,
            int addedCount,
            int removedCount,
            int changedCount,
            int unchangedCount,
            List<String> sampleAddedIsins,
            List<String> sampleRemovedIsins,
            List<String> sampleChangedIsins,
            int tradeIsinsMissingFromMaster,
            Instant createdAt
    ) {}

    private NseCorporateBondCsvParser() {}

    public static ParsedCorpBatch parseCorporateBondReport(Path csvPath) throws IOException {
        List<MarketInstrument> instruments = new ArrayList<>();
        List<InstrumentSnapshot> snapshots = new ArrayList<>();
        List<CanonicalMarketObservation> observations = new ArrayList<>();
        LocalDate reportDate = extractReportDateFromFilename(csvPath.getFileName().toString());
        int lines = 0;

        try (BufferedReader br = Files.newBufferedReader(csvPath, StandardCharsets.UTF_8)) {
            String line;
            boolean headerFound = false;
            Instant now = Instant.now();

            while ((line = br.readLine()) != null) {
                if (line.isBlank()) continue;
                List<String> cols = splitCsv(line);

                if (!headerFound) {
                    if (!cols.isEmpty() && cols.get(0).replace("\uFEFF", "").trim().equalsIgnoreCase("Details report for :-")) {
                        // Ignore
                    }
                    if (!cols.isEmpty() && cols.get(0).contains("Details report for :-")) {
                        String dateStr = cols.get(0).replace("Details report for :-", "").trim();
                        LocalDate parsed = parseDate(dateStr);
                        if (parsed != null) reportDate = parsed;
                    }
                    if (cols.size() >= 24 && "Sectype".equalsIgnoreCase(cols.get(0).replace("\uFEFF", "").trim())) {
                        headerFound = true;
                    }
                    continue;
                }

                lines++;
                if (cols.size() < 25) continue;

                String sectype = cols.get(0).trim();
                String security = cols.get(1).trim();
                String issueName = cols.get(2).trim();
                String issueDesc = cols.get(3).trim();
                String issuer = cols.get(4).trim();
                BigDecimal faceValue = parseDecimal(cols.get(5));
                String creditRating = blankToNull(cols.get(6));
                LocalDate issueDate = parseDate(cols.get(7));
                LocalDate matDate = parseDate(cols.get(8));
                Integer freq = parseFreq(cols.get(11));
                LocalDate lastTrdDate = parseDate(cols.get(16));
                BigDecimal lastTrdPrice = parseDecimal(cols.get(17));
                BigDecimal lastTrdYieldPct = parseDecimal(cols.get(19));
                BigDecimal vwap = parseDecimal(cols.get(20));
                BigDecimal weightedYieldPct = parseDecimal(cols.get(21));
                BigDecimal tradedValCr = parseDecimal(cols.get(22));
                String isin = cols.get(23).trim().toUpperCase(Locale.ROOT);
                String status = cols.get(24).trim();

                if (isin.isBlank()) continue;

                BigDecimal couponDec = parseCouponPercentToDecimal(issueName);
                MarketInstrument inst = new MarketInstrument(
                        isin, sectype, security, issueName, issueDesc,
                        issuer.isBlank() ? security : issuer,
                        MarketInstrument.classifySectype(sectype),
                        couponDec, freq, issueDate, matDate,
                        faceValue != null ? faceValue : BigDecimal.valueOf(100),
                        creditRating, null, "INR", status,
                        lastTrdDate, lastTrdPrice, PROVIDER_ID, now
                );
                instruments.add(inst);
                LocalDate snapDate = reportDate != null ? reportDate : LocalDate.now();
                snapshots.add(new InstrumentSnapshot(isin, snapDate, inst, csvPath.getFileName().toString()));

                if (lastTrdDate != null && (isPositive(lastTrdPrice) || isPositive(vwap))) {
                    Instant mktTs = lastTrdDate.atTime(17, 0).atZone(IST).toInstant();
                    String rawHash = RbiFbilHttpMarketDataProvider.sha256(line);
                    observations.add(new CanonicalMarketObservation(
                            UUID.randomUUID(), isin, isin, PROVIDER_ID, DeliveryMode.EOD,
                            lastTrdDate, mktTs, mktTs, now,
                            null, null, null, null, null, null,
                            isPositive(lastTrdPrice) ? lastTrdPrice : vwap,
                            percentToDecimal(lastTrdYieldPct),
                            tradedValCr,
                            null,
                            isPositive(vwap) ? vwap : lastTrdPrice,
                            percentToDecimal(weightedYieldPct),
                            null, "INR",
                            DataQualityStatus.EOD,
                            "NSE Corporate Bond Report EOD (" + lastTrdDate + ")",
                            csvPath.getFileName().toString(),
                            snapDate + ":" + isin,
                            rawHash, rawHash, SEQ.getAndIncrement()
                    ));
                }
            }
        }
        return new ParsedCorpBatch(reportDate, instruments, snapshots, observations, lines);
    }

    public static ParsedCorpBatch parseCorporateBondTrades(Path csvPath) throws IOException {
        List<CanonicalMarketObservation> observations = new ArrayList<>();
        LocalDate fileDate = extractTradeDateFromFilename(csvPath.getFileName().toString());
        int lines = 0;

        try (BufferedReader br = Files.newBufferedReader(csvPath, StandardCharsets.UTF_8)) {
            String header = br.readLine();
            if (header == null) {
                return new ParsedCorpBatch(fileDate, List.of(), List.of(), List.of(), 0);
            }
            String line;
            Instant now = Instant.now();
            while ((line = br.readLine()) != null) {
                if (line.isBlank()) continue;
                lines++;
                List<String> cols = splitCsv(line);
                if (cols.size() < 8) continue;

                LocalDate tradeDate = parseDate(cols.get(0));
                if (tradeDate == null) tradeDate = fileDate;
                if (fileDate == null) fileDate = tradeDate;

                String isin = cols.get(1).trim().toUpperCase(Locale.ROOT);
                if (isin.isBlank()) continue;

                BigDecimal ltp = parseDecimal(cols.get(2));
                BigDecimal totalValLacs = parseDecimal(cols.get(4));
                BigDecimal tradedValCr = totalValLacs != null
                        ? totalValLacs.divide(BigDecimal.valueOf(100), 6, RoundingMode.HALF_EVEN)
                        : null;
                BigDecimal lastYieldPct = parseDecimal(cols.get(5));
                BigDecimal vwap = parseDecimal(cols.get(6));
                BigDecimal weightedYieldPct = parseDecimal(cols.get(7));

                Instant mktTs = (tradeDate != null ? tradeDate : LocalDate.now()).atTime(17, 0).atZone(IST).toInstant();
                String rawHash = RbiFbilHttpMarketDataProvider.sha256(line);

                observations.add(new CanonicalMarketObservation(
                        UUID.randomUUID(), isin, isin, PROVIDER_ID, DeliveryMode.EOD,
                        tradeDate, mktTs, mktTs, now,
                        null, null, null, null, null, null,
                        isPositive(ltp) ? ltp : vwap,
                        percentToDecimal(lastYieldPct),
                        tradedValCr,
                        null,
                        isPositive(vwap) ? vwap : ltp,
                        percentToDecimal(weightedYieldPct),
                        null, "INR",
                        DataQualityStatus.EOD,
                        "NSE Corporate Bond Daily Trade (" + tradeDate + ")",
                        csvPath.getFileName().toString(),
                        "CBM:" + tradeDate + ":" + isin,
                        rawHash, rawHash, SEQ.getAndIncrement()
                ));
            }
        }
        return new ParsedCorpBatch(fileDate, List.of(), List.of(), observations, lines);
    }

    public static ReconciliationSummary reconcile(
            String providerId,
            LocalDate fromDate,
            List<MarketInstrument> fromList,
            LocalDate toDate,
            List<MarketInstrument> toList,
            List<CanonicalMarketObservation> toTrades) {

        Map<String, MarketInstrument> fromMap = new LinkedHashMap<>();
        for (MarketInstrument mi : fromList) fromMap.put(mi.isin(), mi);

        Map<String, MarketInstrument> toMap = new LinkedHashMap<>();
        for (MarketInstrument mi : toList) toMap.put(mi.isin(), mi);

        List<String> added = new ArrayList<>();
        List<String> removed = new ArrayList<>();
        List<String> changed = new ArrayList<>();
        int unchanged = 0;

        for (String isin : toMap.keySet()) {
            MarketInstrument prev = fromMap.get(isin);
            if (prev == null) {
                added.add(isin);
            } else {
                MarketInstrument curr = toMap.get(isin);
                boolean diff = !Objects.equals(prev.creditRating(), curr.creditRating())
                        || !Objects.equals(prev.listingStatus(), curr.listingStatus())
                        || !Objects.equals(prev.lastTradedPrice(), curr.lastTradedPrice())
                        || !Objects.equals(prev.lastTradedDate(), curr.lastTradedDate());
                if (diff) {
                    changed.add(isin);
                } else {
                    unchanged++;
                }
            }
        }
        for (String isin : fromMap.keySet()) {
            if (!toMap.containsKey(isin)) {
                removed.add(isin);
            }
        }

        Set<String> missingTradeIsins = new LinkedHashSet<>();
        for (CanonicalMarketObservation obs : toTrades) {
            if (obs.isin() != null && !toMap.containsKey(obs.isin())) {
                missingTradeIsins.add(obs.isin());
            }
        }

        return new ReconciliationSummary(
                UUID.randomUUID(),
                providerId,
                fromDate,
                toDate,
                fromMap.size(),
                toMap.size(),
                added.size(),
                removed.size(),
                changed.size(),
                unchanged,
                added.stream().limit(10).toList(),
                removed.stream().limit(10).toList(),
                changed.stream().limit(10).toList(),
                missingTradeIsins.size(),
                Instant.now()
        );
    }

    private static LocalDate extractReportDateFromFilename(String name) {
        // Corporate_bond_report_03-Dec-2026.csv
        int idx = name.lastIndexOf('_');
        if (idx >= 0 && name.toLowerCase(Locale.ROOT).endsWith(".csv")) {
            String part = name.substring(idx + 1, name.length() - 4);
            return parseDate(part);
        }
        return null;
    }

    private static LocalDate extractTradeDateFromFilename(String name) {
        // cbm_trd20261203.csv
        String digits = name.replaceAll("\\D+", "");
        if (digits.length() == 8) {
            try {
                return LocalDate.parse(digits, DateTimeFormatter.BASIC_ISO_DATE);
            } catch (Exception ignored) {}
        }
        return null;
    }

    private static LocalDate parseDate(String s) {
        if (s == null || s.isBlank() || "-".equals(s.trim())) return null;
        try {
            return LocalDate.parse(s.trim(), NSE_DATE);
        } catch (Exception e) {
            return null;
        }
    }

    private static BigDecimal parseDecimal(String s) {
        if (s == null || s.isBlank() || "-".equals(s.trim())) return null;
        try {
            return new BigDecimal(s.trim());
        } catch (Exception e) {
            return null;
        }
    }

    private static BigDecimal percentToDecimal(BigDecimal pct) {
        if (pct == null) return null;
        return pct.divide(BigDecimal.valueOf(100), 8, RoundingMode.HALF_EVEN);
    }

    private static boolean isPositive(BigDecimal d) {
        return d != null && d.signum() > 0;
    }

    private static String blankToNull(String s) {
        return (s == null || s.isBlank()) ? null : s.trim();
    }

    private static BigDecimal parseCouponPercentToDecimal(String issueName) {
        if (issueName == null || !issueName.contains("%")) return null;
        try {
            String num = issueName.replace("%", "").trim();
            return new BigDecimal(num).divide(BigDecimal.valueOf(100), 8, RoundingMode.HALF_EVEN);
        } catch (Exception e) {
            return null;
        }
    }

    private static Integer parseFreq(String s) {
        if (s == null || s.isBlank()) return null;
        String t = s.trim().toLowerCase(Locale.ROOT);
        try {
            return Integer.parseInt(t);
        } catch (NumberFormatException ignored) {}
        return switch (t) {
            case "yearly", "annual" -> 1;
            case "half yearly", "semi-annual", "semi annual" -> 2;
            case "quarterly" -> 4;
            case "monthly" -> 12;
            case "zero", "on maturity" -> 0;
            default -> null;
        };
    }

    private static List<String> splitCsv(String line) {
        List<String> out = new ArrayList<>();
        StringBuilder sb = new StringBuilder();
        boolean inQuotes = false;
        for (int i = 0; i < line.length(); i++) {
            char c = line.charAt(i);
            if (c == '"') {
                inQuotes = !inQuotes;
            } else if (c == ',' && !inQuotes) {
                out.add(sb.toString());
                sb.setLength(0);
            } else {
                sb.append(c);
            }
        }
        out.add(sb.toString());
        return out;
    }
}
