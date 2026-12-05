package com.yubiquant.engine.marketdata;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

/**
 * Deterministic freshness and quality classification engine across EOD, Intraday, and Real-Time feeds.
 * Enforces that EOD observations always remain EOD regardless of download time, and delayed feeds
 * never masquerade as LIVE.
 */
public final class DataFreshnessEngine {

    private static final Pattern ISIN_PATTERN = Pattern.compile("^[A-Z]{2}[A-Z0-9]{9}[0-9]$");
    private static final BigDecimal MIN_PRICE = new BigDecimal("1.0");
    private static final BigDecimal MAX_PRICE = new BigDecimal("500.0");
    private static final BigDecimal MIN_YIELD = new BigDecimal("-0.05");
    private static final BigDecimal MAX_YIELD = new BigDecimal("0.60");

    public record ValidationResult(
            CanonicalMarketObservation observation,
            List<String> anomalyCodes,
            boolean quarantined
    ) {}

    private DataFreshnessEngine() {}

    public static boolean isValidIsin(String isin) {
        return isin != null && ISIN_PATTERN.matcher(isin.trim().toUpperCase()).matches();
    }

    public static ValidationResult evaluate(
            CanonicalMarketObservation obs,
            boolean authorizedRealtime,
            Duration realtimeFreshnessWindow,
            Duration intradayStaleWindow,
            Instant now) {

        List<String> issues = new ArrayList<>();
        boolean reject = false;
        boolean quarantine = false;

        if (obs.isin() != null && !obs.isin().isBlank() && !isValidIsin(obs.isin())) {
            issues.add("INVALID_ISIN:" + obs.isin());
            quarantine = true;
        }
        if (obs.currency() == null || obs.currency().isBlank()) {
            issues.add("MISSING_CURRENCY");
            reject = true;
        }
        if (obs.providerId() == null || obs.providerId().isBlank()) {
            issues.add("MISSING_PROVIDER_ID");
            reject = true;
        }
        BigDecimal price = obs.lastTradedPrice() != null ? obs.lastTradedPrice() : obs.cleanPrice();
        BigDecimal yld = obs.lastTradedYield();
        if (price == null && yld == null && obs.bidPrice() == null && obs.offerPrice() == null) {
            issues.add("NO_PRICE_OR_YIELD");
            reject = true;
        }
        if (price != null && (price.compareTo(MIN_PRICE) < 0 || price.compareTo(MAX_PRICE) > 0)) {
            issues.add("OUTLIER_PRICE:" + price);
            quarantine = true;
        }
        if (yld != null && (yld.compareTo(MIN_YIELD) < 0 || yld.compareTo(MAX_YIELD) > 0)) {
            issues.add("OUTLIER_YIELD:" + yld);
            quarantine = true;
        }
        if (obs.tradedValueCr() != null && obs.tradedValueCr().signum() < 0) {
            issues.add("NEGATIVE_VOLUME");
            reject = true;
        }
        if (obs.marketTimestamp() != null && obs.marketTimestamp().isAfter(now.plus(Duration.ofMinutes(5)))) {
            issues.add("FUTURE_TIMESTAMP");
            reject = true;
        }

        DataQualityStatus status;
        String reason;
        if (reject) {
            status = DataQualityStatus.REJECTED;
            reason = "Rejected: " + String.join(", ", issues);
        } else if (obs.qualityStatus() == DataQualityStatus.FALLBACK) {
            status = DataQualityStatus.FALLBACK;
            reason = obs.statusReason() != null ? obs.statusReason() : "Fallback reference observation";
        } else {
            switch (obs.deliveryMode()) {
                case EOD -> {
                    status = DataQualityStatus.EOD;
                    reason = "Official Exchange End-of-Day observation (marketDate=" + obs.marketDate() + ")"
                            + (quarantine ? " [ANOMALY_FLAGGED: " + String.join(",", issues) + "]" : "");
                }
                case INTRADAY -> {
                    Duration age = obs.marketTimestamp() != null ? Duration.between(obs.marketTimestamp(), now) : Duration.ZERO;
                    if (age.compareTo(intradayStaleWindow) > 0) {
                        status = DataQualityStatus.STALE;
                        reason = "Intraday observation age " + age.toMinutes() + "m exceeds stale threshold";
                    } else {
                        status = DataQualityStatus.DELAYED;
                        reason = "Authorized intraday delayed feed (age=" + age.toSeconds() + "s)";
                    }
                }
                case REALTIME -> {
                    Duration age = obs.marketTimestamp() != null ? Duration.between(obs.marketTimestamp(), now) : Duration.ZERO;
                    if (!authorizedRealtime) {
                        status = DataQualityStatus.DELAYED;
                        reason = "Real-time stream not authorized as LIVE; downgraded to DELAYED";
                    } else if (age.compareTo(realtimeFreshnessWindow) > 0) {
                        status = DataQualityStatus.STALE;
                        reason = "Real-time observation age " + age.toSeconds() + "s exceeds live threshold";
                    } else {
                        status = DataQualityStatus.LIVE;
                        reason = "Authorized real-time LIVE observation";
                    }
                }
                default -> {
                    status = DataQualityStatus.UNAVAILABLE;
                    reason = "Unknown delivery mode";
                }
            }
        }

        return new ValidationResult(obs.withStatus(status, reason), List.copyOf(issues), quarantine || reject);
    }
}
