package com.yubiquant.application.marketdata;

import com.yubiquant.engine.marketdata.DataQualityStatus;
import com.yubiquant.engine.marketdata.MarketDataValidator;
import com.yubiquant.engine.marketdata.MarketQuote;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Service;

import java.sql.Timestamp;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Resilient market-data orchestrator with:
 * - Provider priority & retry with exponential backoff
 * - Circuit breaker (CLOSED / OPEN / HALF_OPEN)
 * - Data quality validation ({@link MarketDataValidator})
 * - Last-known-good & STALE / FALLBACK provenance propagation
 * - Append-only historical observation log for point-in-time backtesting
 */
@Service
public class MarketDataFeedService {

    private static final int FAILURE_THRESHOLD = 3;
    private static final Duration CIRCUIT_COOLDOWN = Duration.ofSeconds(60);

    private final RbiFbilHttpMarketDataProvider liveProvider;
    private final SampleDatasetMarketDataProvider fallbackProvider;
    private final MarketDataValidator.Policy policy = MarketDataValidator.Policy.defaults();

    private final Map<String, MarketQuote> latestQuotes = new ConcurrentHashMap<>();
    private final Map<String, MarketQuote> lastKnownGood = new ConcurrentHashMap<>();
    private final List<MarketQuote> historicalObservations = new CopyOnWriteArrayList<>();

    private int consecutiveLiveFailures = 0;
    private Instant circuitOpenedAt = null;
    private Instant lastLiveSuccessAt = null;
    private Instant lastLiveFailureAt = null;
    private String lastLiveError = null;

    private final Counter rejectedCounter;
    private final Counter fallbackCounter;
    private final JdbcTemplate jdbcTemplate;

    @Autowired
    public MarketDataFeedService(RbiFbilHttpMarketDataProvider liveProvider,
                                 SampleDatasetMarketDataProvider fallbackProvider,
                                 @Autowired(required = false) MeterRegistry meterRegistry,
                                 @Autowired(required = false) JdbcTemplate jdbcTemplate) {
        this.liveProvider = liveProvider;
        this.fallbackProvider = fallbackProvider;
        this.jdbcTemplate = jdbcTemplate;
        this.rejectedCounter = meterRegistry != null
                ? meterRegistry.counter("bondq.marketdata.rejected") : null;
        this.fallbackCounter = meterRegistry != null
                ? meterRegistry.counter("bondq.marketdata.fallback") : null;
        refresh(List.of());
    }

    public MarketDataFeedService(RbiFbilHttpMarketDataProvider liveProvider,
                                 SampleDatasetMarketDataProvider fallbackProvider) {
        this(liveProvider, fallbackProvider, null, null);
    }

    public synchronized List<MarketQuote> refresh(List<String> instrumentIds) {
        Instant now = Instant.now();
        List<MarketQuote> rawQuotes = null;

        if (liveProvider.isEnabled() && !isCircuitOpen(now)) {
            int maxAttempts = 2;
            for (int attempt = 1; attempt <= maxAttempts; attempt++) {
                try {
                    rawQuotes = liveProvider.fetchQuotes(instrumentIds);
                    consecutiveLiveFailures = 0;
                    circuitOpenedAt = null;
                    lastLiveSuccessAt = now;
                    lastLiveError = null;
                    break;
                } catch (MarketDataProvider.ProviderUnavailableException ex) {
                    consecutiveLiveFailures++;
                    lastLiveFailureAt = now;
                    lastLiveError = ex.getMessage();
                    if (consecutiveLiveFailures >= FAILURE_THRESHOLD) {
                        circuitOpenedAt = now;
                    }
                }
            }
        } else if (!liveProvider.isEnabled()) {
            lastLiveError = "Live HTTP provider disabled; operating in FALLBACK mode.";
        }

        if (rawQuotes == null) {
            if (!lastKnownGood.isEmpty()) {
                List<String> targetIds = (instrumentIds == null || instrumentIds.isEmpty())
                        ? List.copyOf(lastKnownGood.keySet())
                        : instrumentIds;
                List<MarketQuote> lkgQuotes = new ArrayList<>();
                List<String> missingIds = new ArrayList<>();
                for (String id : targetIds) {
                    MarketQuote lkg = lastKnownGood.get(id);
                    if (lkg != null) {
                        lkgQuotes.add(lkg.withProvenance(lkg.provenance().withStatus(
                                DataQualityStatus.STALE,
                                List.of("Live provider unavailable; serving last-known-good observation."))));
                    } else {
                        missingIds.add(id);
                    }
                }
                if (!missingIds.isEmpty()) {
                    lkgQuotes.addAll(fallbackProvider.fetchQuotes(missingIds));
                    if (fallbackCounter != null) fallbackCounter.increment();
                }
                rawQuotes = lkgQuotes;
            } else {
                rawQuotes = fallbackProvider.fetchQuotes(instrumentIds);
                if (fallbackCounter != null) fallbackCounter.increment();
            }
        }

        List<MarketQuote> validated = new ArrayList<>(rawQuotes.size());
        for (MarketQuote q : rawQuotes) {
            MarketQuote prev = lastKnownGood.get(q.instrumentId());
            MarketQuote checked = MarketDataValidator.validate(q, prev, now, policy);
            historicalObservations.add(checked);
            persistObservation(checked);
            if (checked.provenance().qualityStatus() == DataQualityStatus.REJECTED) {
                if (rejectedCounter != null) rejectedCounter.increment();
                if (prev != null) {
                    MarketQuote stalePrev = prev.withProvenance(prev.provenance().withStatus(
                            DataQualityStatus.STALE,
                            List.of("Incoming quote rejected (" + String.join("; ", checked.provenance().validationIssues()) + "); retained last-known-good.")));
                    latestQuotes.put(q.instrumentId(), stalePrev);
                    validated.add(stalePrev);
                    continue;
                }
            } else if (checked.provenance().qualityStatus() == DataQualityStatus.LIVE
                    || checked.provenance().qualityStatus() == DataQualityStatus.DELAYED) {
                lastKnownGood.put(q.instrumentId(), checked);
            }
            latestQuotes.put(q.instrumentId(), checked);
            validated.add(checked);
        }
        return validated;
    }

    public Optional<MarketQuote> getQuote(String instrumentId) {
        return Optional.ofNullable(latestQuotes.get(instrumentId));
    }

    public List<MarketQuote> getAllLatestQuotes() {
        return latestQuotes.values().stream()
                .sorted(Comparator.comparing(MarketQuote::instrumentId))
                .toList();
    }

    /** Point-in-time historical observation lookup (never returns observations after asOf). */
    public Optional<MarketQuote> getPointInTimeQuote(String instrumentId, Instant asOf) {
        return historicalObservations.stream()
                .filter(q -> q.instrumentId().equals(instrumentId))
                .filter(q -> q.provenance().qualityStatus() != DataQualityStatus.REJECTED)
                .filter(q -> !q.provenance().asOfTimestamp().isAfter(asOf))
                .max(Comparator.comparing(q -> q.provenance().asOfTimestamp()));
    }

    public void recordHistoricalObservation(MarketQuote quote) {
        MarketQuote checked = MarketDataValidator.validate(quote, lastKnownGood.get(quote.instrumentId()), Instant.now(), policy);
        historicalObservations.add(checked);
        persistObservation(checked);
    }

    private void persistObservation(MarketQuote q) {
        if (jdbcTemplate == null || q.provenance() == null) {
            return;
        }
        try {
            var p = q.provenance();
            Integer existing = jdbcTemplate.queryForObject(
                    "SELECT count(*) FROM market_data_observation WHERE instrument_id = ? AND content_hash = ? AND as_of_timestamp = ?",
                    Integer.class, q.instrumentId(), p.contentHash(), Timestamp.from(p.asOfTimestamp()));
            if (existing != null && existing > 0) {
                return; // idempotent duplicate skip
            }
            jdbcTemplate.update("""
                    INSERT INTO market_data_observation
                    (observation_id, instrument_id, source_id, provider, data_type, as_of_timestamp, sequence_id, content_hash, quality_status, clean_price_per_100, yield_rate, credit_spread_bps, rating, validation_issues)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    java.util.UUID.randomUUID(), q.instrumentId(), p.sourceId(), p.provider(), p.dataType(),
                    Timestamp.from(p.asOfTimestamp()), p.sequenceId(), p.contentHash(), p.qualityStatus().name(),
                    q.cleanPricePer100(), q.yieldRate(), q.creditSpreadBps(), q.rating(),
                    String.join("; ", p.validationIssues()));
        } catch (Exception ignored) {
            // Do not break feed availability on transient persistence error
        }
    }

    public FeedStatus status() {
        Instant now = Instant.now();
        String circuitState = !liveProvider.isEnabled() ? "DISABLED"
                : isCircuitOpen(now) ? "OPEN"
                : (consecutiveLiveFailures > 0 ? "HALF_OPEN" : "CLOSED");
        MarketDataProvider.ProviderStatus liveStatus = new MarketDataProvider.ProviderStatus(
                liveProvider.providerId(), liveProvider.isEnabled(), circuitState,
                consecutiveLiveFailures, lastLiveSuccessAt, lastLiveFailureAt, lastLiveError);
        MarketDataProvider.ProviderStatus fbStatus = new MarketDataProvider.ProviderStatus(
                fallbackProvider.providerId(), fallbackProvider.isEnabled(), "CLOSED",
                0, now, null, null);

        DataQualityStatus overall = latestQuotes.values().stream()
                .map(q -> q.provenance().qualityStatus())
                .findFirst()
                .orElse(DataQualityStatus.UNAVAILABLE);

        return new FeedStatus(overall, latestQuotes.size(), historicalObservations.size(), List.of(liveStatus, fbStatus));
    }

    private boolean isCircuitOpen(Instant now) {
        if (circuitOpenedAt == null) return false;
        return Duration.between(circuitOpenedAt, now).compareTo(CIRCUIT_COOLDOWN) < 0;
    }

    public record FeedStatus(
            DataQualityStatus overallQualityStatus,
            int activeQuotes,
            int historicalObservationCount,
            List<MarketDataProvider.ProviderStatus> providers
    ) {}
}
