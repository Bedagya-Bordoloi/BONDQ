package com.yubiquant.engine.marketdata;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

/**
 * Pure data-quality validator for incoming market quotes:
 * checks missing values, price/yield bounds, currency, future timestamps,
 * freshness/staleness, and sudden jump anomalies against last-known-good quotes.
 */
public final class MarketDataValidator {

    public record Policy(
            Duration maxFreshAge,
            Duration maxStaleAge,
            BigDecimal minPricePer100,
            BigDecimal maxPricePer100,
            BigDecimal minYieldRate,
            BigDecimal maxYieldRate,
            BigDecimal maxJumpBps
    ) {
        public static Policy defaults() {
            return new Policy(
                    Duration.ofMinutes(15),
                    Duration.ofHours(24),
                    new BigDecimal("10.0"),
                    new BigDecimal("300.0"),
                    new BigDecimal("-0.05"),
                    new BigDecimal("0.60"),
                    new BigDecimal("150.0")
            );
        }
    }

    private MarketDataValidator() {}

    public static MarketQuote validate(MarketQuote quote, MarketQuote previousGood, Instant now, Policy policy) {
        List<String> issues = new ArrayList<>();
        boolean reject = false;
        boolean stale = false;

        if (quote == null || quote.provenance() == null) {
            throw new IllegalArgumentException("quote and provenance are required");
        }
        DataProvenance prov = quote.provenance();

        if (quote.instrumentId() == null || quote.instrumentId().isBlank()) {
            issues.add("Missing instrumentId");
            reject = true;
        }
        if (prov.currency() == null || prov.currency().isBlank()) {
            issues.add("Missing currency");
            reject = true;
        }
        if (quote.cleanPricePer100() == null && quote.yieldRate() == null) {
            issues.add("Both cleanPricePer100 and yieldRate are missing");
            reject = true;
        }
        if (quote.cleanPricePer100() != null) {
            if (quote.cleanPricePer100().compareTo(policy.minPricePer100()) < 0
                    || quote.cleanPricePer100().compareTo(policy.maxPricePer100()) > 0) {
                issues.add("cleanPricePer100 out of bounds: " + quote.cleanPricePer100());
                reject = true;
            }
        }
        if (quote.yieldRate() != null) {
            if (quote.yieldRate().compareTo(policy.minYieldRate()) < 0
                    || quote.yieldRate().compareTo(policy.maxYieldRate()) > 0) {
                issues.add("yieldRate out of bounds: " + quote.yieldRate());
                reject = true;
            }
        }
        if (prov.asOfTimestamp() == null) {
            issues.add("Missing asOfTimestamp");
            reject = true;
        } else {
            if (prov.asOfTimestamp().isAfter(now.plus(Duration.ofMinutes(5)))) {
                issues.add("Future asOfTimestamp detected: " + prov.asOfTimestamp());
                reject = true;
            }
            Duration age = Duration.between(prov.asOfTimestamp(), now);
            if (age.compareTo(policy.maxFreshAge()) > 0) {
                issues.add("Observation age " + age.toMinutes() + "m exceeds fresh threshold " + policy.maxFreshAge().toMinutes() + "m");
                stale = true;
            }
        }
        if (previousGood != null && quote.yieldRate() != null && previousGood.yieldRate() != null) {
            BigDecimal diffBps = quote.yieldRate().subtract(previousGood.yieldRate())
                    .abs().multiply(BigDecimal.valueOf(10_000));
            if (diffBps.compareTo(policy.maxJumpBps()) > 0) {
                issues.add("Sudden yield jump of " + diffBps + " bps vs previous good quote");
            }
        }

        DataQualityStatus finalStatus;
        if (reject) {
            finalStatus = DataQualityStatus.REJECTED;
        } else if (prov.qualityStatus() == DataQualityStatus.FALLBACK) {
            finalStatus = DataQualityStatus.FALLBACK;
        } else if (stale) {
            finalStatus = DataQualityStatus.STALE;
        } else {
            finalStatus = prov.qualityStatus();
        }
        return quote.withProvenance(prov.withStatus(finalStatus, issues));
    }
}
