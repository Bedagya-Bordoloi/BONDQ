package com.yubiquant.application.marketdata.eod;

import com.yubiquant.application.marketdata.RbiFbilHttpMarketDataProvider;
import com.yubiquant.engine.marketdata.CanonicalMarketObservation;
import com.yubiquant.engine.marketdata.DataQualityStatus;
import com.yubiquant.engine.marketdata.DeliveryMode;
import com.yubiquant.engine.marketdata.MarketInstrument;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicLong;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Dedicated parser for genuine NSE Wholesale Debt Market (WDM) EOD archives:
 * - {@code wdmlist_*.zip} -> {@code wdmlist_*.csv} (10,600+ ISIN instrument master + last traded EOD price)
 * - {@code dly*.zip} -> {@code trd*_sett.csv} (daily WDM trades with Weighted YTM, Last Traded Price, Traded Value)
 */
public final class NseWdmZipParser {

    private static final DateTimeFormatter NSE_DATE = DateTimeFormatter.ofPattern("dd-MMM-yyyy", Locale.ENGLISH);
    private static final ZoneId IST = ZoneId.of("Asia/Kolkata");
    private static final AtomicLong SEQ = new AtomicLong(1);

    public record ParsedNseBatch(
            List<MarketInstrument> instruments,
            List<CanonicalMarketObservation> observations,
            int rawLinesParsed
    ) {}

    private NseWdmZipParser() {}

    public static ParsedNseBatch parseWdmListZip(Path zipPath) throws IOException {
        List<MarketInstrument> instruments = new ArrayList<>();
        List<CanonicalMarketObservation> observations = new ArrayList<>();
        int lines = 0;

        try (ZipFile zf = new ZipFile(zipPath.toFile(), StandardCharsets.UTF_8)) {
            Enumeration<? extends ZipEntry> entries = zf.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                if (!entry.getName().toLowerCase().endsWith(".csv")) continue;
                try (BufferedReader br = new BufferedReader(new InputStreamReader(zf.getInputStream(entry), StandardCharsets.UTF_8))) {
                    String header = br.readLine();
                    if (header == null) continue;
                    String line;
                    Instant now = Instant.now();
                    while ((line = br.readLine()) != null) {
                        if (line.isBlank()) continue;
                        lines++;
                        List<String> cols = splitCsv(line);
                        if (cols.size() < 13) continue;

                        String sectype = cols.get(0).trim();
                        String security = cols.get(1).trim();
                        String issueName = cols.get(2).trim();
                        String issueDesc = cols.get(3).trim();
                        LocalDate issueDate = parseDate(cols.get(4));
                        LocalDate matDate = parseDate(cols.get(5));
                        Integer freq = parseFreq(cols.get(8));
                        LocalDate lastTrdDate = parseDate(cols.get(9));
                        BigDecimal lastTrdPrice = parseDecimal(cols.get(10));
                        String isin = cols.get(11).trim().toUpperCase();
                        String status = cols.get(12).trim();
                        if (isin.isBlank()) continue;

                        BigDecimal couponDec = parseCouponPercentToDecimal(issueName);
                        MarketInstrument inst = new MarketInstrument(
                                isin, sectype, security, issueName, issueDesc,
                                security, MarketInstrument.classifySectype(sectype),
                                couponDec, freq, issueDate, matDate,
                                BigDecimal.valueOf(100), null, null, "INR", status,
                                lastTrdDate, lastTrdPrice, "NSE_WDM_EOD", now);
                        instruments.add(inst);

                        if (lastTrdDate != null && lastTrdPrice != null && lastTrdPrice.signum() > 0) {
                            Instant mktTs = lastTrdDate.atTime(17, 0).atZone(IST).toInstant();
                            String rawHash = RbiFbilHttpMarketDataProvider.sha256(line);
                            observations.add(new CanonicalMarketObservation(
                                    UUID.randomUUID(), isin, isin, "NSE_WDM_EOD", DeliveryMode.EOD,
                                    lastTrdDate, mktTs, mktTs, now,
                                    null, null, null, null, null, null,
                                    lastTrdPrice, null, null, null,
                                    lastTrdPrice, null, null, "INR",
                                    DataQualityStatus.EOD,
                                    "NSE WDM Listed Last Traded EOD (" + lastTrdDate + ")",
                                    zipPath.getFileName() + "/" + entry.getName(),
                                    sectype + ":" + security + ":" + issueName,
                                    rawHash, rawHash, SEQ.getAndIncrement()
                            ));
                        }
                    }
                }
            }
        }
        return new ParsedNseBatch(instruments, observations, lines);
    }

    public static ParsedNseBatch parseDailyTradesZip(Path zipPath, List<MarketInstrument> knownInstruments) throws IOException {
        Map<String, String> keyToIsin = new HashMap<>();
        for (MarketInstrument mi : knownInstruments) {
            keyToIsin.put(lookupKey(mi.sectype(), mi.securityCode(), mi.issueName()), mi.isin());
        }

        List<CanonicalMarketObservation> observations = new ArrayList<>();
        int lines = 0;
        try (ZipFile zf = new ZipFile(zipPath.toFile(), StandardCharsets.UTF_8)) {
            Enumeration<? extends ZipEntry> entries = zf.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName().toLowerCase();
                if (!name.startsWith("trd") || !name.endsWith(".csv")) continue;

                try (BufferedReader br = new BufferedReader(new InputStreamReader(zf.getInputStream(entry), StandardCharsets.UTF_8))) {
                    String header = br.readLine();
                    if (header == null) continue;
                    String line;
                    Instant now = Instant.now();
                    while ((line = br.readLine()) != null) {
                        if (line.isBlank()) continue;
                        lines++;
                        List<String> cols = splitCsv(line);
                        if (cols.size() < 13) continue;

                        LocalDate tradeDate = parseDate(cols.get(0));
                        String sectype = cols.get(1).trim();
                        String security = cols.get(2).trim();
                        String issueName = cols.get(3).trim();
                        Integer numTrades = parseInt(cols.get(6));
                        BigDecimal tradedValCr = parseDecimal(cols.get(7));
                        BigDecimal ltp = parseDecimal(cols.get(10));
                        BigDecimal vwap = parseDecimal(cols.get(11));
                        BigDecimal ytmPct = parseDecimal(cols.get(12));
                        BigDecimal ytmDec = ytmPct != null
                                ? ytmPct.divide(BigDecimal.valueOf(100), 8, RoundingMode.HALF_EVEN)
                                : null;

                        String isin = keyToIsin.get(lookupKey(sectype, security, issueName));
                        String instId = isin != null ? isin : (sectype + "-" + security + "-" + issueName);
                        Instant mktTs = (tradeDate != null ? tradeDate : LocalDate.now()).atTime(17, 0).atZone(IST).toInstant();
                        String rawHash = RbiFbilHttpMarketDataProvider.sha256(line);

                        observations.add(new CanonicalMarketObservation(
                                UUID.randomUUID(), isin, instId, "NSE_WDM_EOD", DeliveryMode.EOD,
                                tradeDate, mktTs, mktTs, now,
                                null, null, null, null, null, null,
                                ltp != null ? ltp : vwap, ytmDec, tradedValCr, numTrades,
                                vwap != null ? vwap : ltp, null, null, "INR",
                                DataQualityStatus.EOD,
                                "NSE WDM Daily Trade Report (" + tradeDate + ")",
                                zipPath.getFileName() + "/" + entry.getName(),
                                sectype + ":" + security + ":" + issueName + ":" + cols.get(4).trim(),
                                rawHash, rawHash, SEQ.getAndIncrement()
                        ));
                    }
                }
            }
        }
        return new ParsedNseBatch(List.of(), observations, lines);
    }

    private static String lookupKey(String sectype, String security, String issueName) {
        return (sectype == null ? "" : sectype.trim().toUpperCase()) + "|"
                + (security == null ? "" : security.trim().toUpperCase()) + "|"
                + (issueName == null ? "" : issueName.trim().toUpperCase());
    }

    private static LocalDate parseDate(String s) {
        if (s == null || s.isBlank()) return null;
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

    private static Integer parseInt(String s) {
        if (s == null || s.isBlank()) return null;
        try {
            return Integer.parseInt(s.trim());
        } catch (Exception e) {
            return null;
        }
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
        return switch (s.trim().toLowerCase()) {
            case "yearly", "annual" -> 1;
            case "half yearly", "semi-annual", "semi annual" -> 2;
            case "quarterly" -> 4;
            case "monthly" -> 12;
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
