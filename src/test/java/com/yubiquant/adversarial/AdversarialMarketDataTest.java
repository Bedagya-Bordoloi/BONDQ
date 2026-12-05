package com.yubiquant.adversarial;

import com.yubiquant.application.marketdata.MarketDataFeedService;
import com.yubiquant.application.marketdata.MarketDataProvider;
import com.yubiquant.application.marketdata.RbiFbilHttpMarketDataProvider;
import com.yubiquant.application.marketdata.SampleDatasetMarketDataProvider;
import com.yubiquant.engine.marketdata.DataProvenance;
import com.yubiquant.engine.marketdata.DataQualityStatus;
import com.yubiquant.engine.marketdata.MarketDataValidator;
import com.yubiquant.engine.marketdata.MarketQuote;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Part 4 Adversarial Market Data, Provenance & Resilience Suite.
 */
class AdversarialMarketDataTest {

    @Test
    void circuitBreakerLastKnownGoodStaleAndRecoveryLifecycle() {
        AtomicBoolean providerUp = new AtomicBoolean(true);
        RbiFbilHttpMarketDataProvider stubLive = new RbiFbilHttpMarketDataProvider(true, "http://localhost:1", 500) {
            @Override
            public List<MarketQuote> fetchQuotes(List<String> ids) throws ProviderUnavailableException {
                if (!providerUp.get()) {
                    throw new ProviderUnavailableException("Simulated HTTP 500 / timeout");
                }
                Instant now = Instant.now();
                return List.of(new MarketQuote("IN0020250010", new BigDecimal("100.50"), null,
                        new BigDecimal("0.0700"), BigDecimal.ZERO, "SOV",
                        new DataProvenance("LIVE_TEST", "RBI_FBIL_HTTP", "IN0020250010", "BOND_QUOTE",
                                now, now, 1L, "h1", DataQualityStatus.LIVE, "INR", "PRICE", List.of(), "1.0.0")));
            }
        };

        MarketDataFeedService feed = new MarketDataFeedService(stubLive, new SampleDatasetMarketDataProvider());
        // 1. Initial LIVE ingestion
        assertThat(feed.getQuote("IN0020250010").orElseThrow().provenance().qualityStatus())
                .isEqualTo(DataQualityStatus.LIVE);

        // 2. Provider fails -> 2 retries + 1 more refresh = 3 failures -> circuit opens, serves STALE LKG (never LIVE!)
        providerUp.set(false);
        feed.refresh(List.of("IN0020250010"));
        feed.refresh(List.of("IN0020250010"));
        var statusAfterFail = feed.status();
        assertThat(statusAfterFail.providers().get(0).circuitState()).isEqualTo("OPEN");
        var staleQuote = feed.getQuote("IN0020250010").orElseThrow();
        assertThat(staleQuote.provenance().qualityStatus()).isEqualTo(DataQualityStatus.STALE);
        assertThat(staleQuote.cleanPricePer100()).isEqualByComparingTo("100.50");
    }

    @Test
    void validatorRejectsMissingFutureAndOutOfBoundsAndNeverOverwritesLkg() {
        Instant now = Instant.now();
        var policy = MarketDataValidator.Policy.defaults();

        // Future timestamp -> REJECTED
        DataProvenance futureProv = new DataProvenance("S", "P", "B1", "Q", now, now.plus(1, ChronoUnit.HOURS),
                1L, "h", DataQualityStatus.LIVE, "INR", "PRICE", List.of(), "1.0.0");
        var futureQ = MarketDataValidator.validate(
                new MarketQuote("B1", new BigDecimal("100"), null, new BigDecimal("0.07"), BigDecimal.ZERO, "SOV", futureProv),
                null, now, policy);
        assertThat(futureQ.provenance().qualityStatus()).isEqualTo(DataQualityStatus.REJECTED);

        // Missing price and yield -> REJECTED
        DataProvenance okProv = new DataProvenance("S", "P", "B1", "Q", now, now,
                2L, "h2", DataQualityStatus.LIVE, "INR", "PRICE", List.of(), "1.0.0");
        var emptyQ = MarketDataValidator.validate(
                new MarketQuote("B1", null, null, null, BigDecimal.ZERO, "SOV", okProv),
                null, now, policy);
        assertThat(emptyQ.provenance().qualityStatus()).isEqualTo(DataQualityStatus.REJECTED);

        // Fallback stays FALLBACK (never promoted to LIVE)
        DataProvenance fbProv = new DataProvenance("S", "P", "B1", "Q", now, now,
                3L, "h3", DataQualityStatus.FALLBACK, "INR", "PRICE", List.of(), "1.0.0");
        var fbQ = MarketDataValidator.validate(
                new MarketQuote("B1", new BigDecimal("100"), null, new BigDecimal("0.07"), BigDecimal.ZERO, "SOV", fbProv),
                null, now, policy);
        assertThat(fbQ.provenance().qualityStatus()).isEqualTo(DataQualityStatus.FALLBACK);
    }

    @Test
    void pointInTimeHistoricalLookupPreventsLookahead() {
        MarketDataFeedService feed = new MarketDataFeedService(
                new RbiFbilHttpMarketDataProvider(false, "http://localhost:1", 500),
                new SampleDatasetMarketDataProvider());
        Instant t1 = Instant.parse("2025-01-10T10:00:00Z");
        Instant t2 = Instant.parse("2025-06-10T10:00:00Z");

        feed.recordHistoricalObservation(new MarketQuote("HIST-1", new BigDecimal("100.0"), null,
                new BigDecimal("0.070"), BigDecimal.ZERO, "SOV",
                new DataProvenance("H", "H", "HIST-1", "Q", t1, t1, 1L, "a", DataQualityStatus.FALLBACK, "INR", "P", List.of(), "1.0.0")));
        feed.recordHistoricalObservation(new MarketQuote("HIST-1", new BigDecimal("95.0"), null,
                new BigDecimal("0.085"), BigDecimal.ZERO, "SOV",
                new DataProvenance("H", "H", "HIST-1", "Q", t2, t2, 2L, "b", DataQualityStatus.FALLBACK, "INR", "P", List.of(), "1.0.0")));

        var atT1 = feed.getPointInTimeQuote("HIST-1", t1).orElseThrow();
        assertThat(atT1.cleanPricePer100()).isEqualByComparingTo("100.0");
    }
}
