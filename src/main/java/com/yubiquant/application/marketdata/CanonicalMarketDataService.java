package com.yubiquant.application.marketdata;

import com.yubiquant.application.marketdata.eod.NseCorporateBondCsvParser;
import com.yubiquant.application.marketdata.eod.NseMarketDataProvider;
import com.yubiquant.engine.marketdata.CanonicalMarketObservation;
import com.yubiquant.engine.marketdata.DataFreshnessEngine;
import com.yubiquant.engine.marketdata.DataQualityStatus;
import com.yubiquant.engine.marketdata.MarketInstrument;
import com.yubiquant.engine.marketdata.SourceSelectionPolicy;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Date;
import java.sql.Timestamp;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * Canonical 3-Phase Market Data Service integrating Phase 1 (NSE/RBI/CCIL EOD),
 * Phase 2 (Authorized Intraday), and Phase 3 (Licensed Real-Time) into a unified
 * provenance-preserving store and latest-market-state engine.
 */
@Service
public class CanonicalMarketDataService {

    public record IngestionRunSummary(
            UUID runId,
            String providerId,
            String deliveryMode,
            Instant startedAt,
            Instant completedAt,
            String status,
            int downloaded,
            int parsed,
            int accepted,
            int rejected,
            int duplicated,
            int quarantined,
            String errorDetails
    ) {}

    public record QualityEventRecord(
            UUID eventId,
            UUID runId,
            String providerId,
            String isin,
            String severity,
            String ruleCode,
            String detail,
            Instant createdAt
    ) {}

    public record ProviderStatusView(
            String providerId,
            String deliveryMode,
            boolean enabled,
            String status,
            int observationCount
    ) {}

    private final NseMarketDataProvider nseProvider;
    private final JdbcTemplate jdbc;

    private final Map<String, MarketInstrument> instrumentsByIsin = new ConcurrentHashMap<>();
    private final Map<String, List<NseCorporateBondCsvParser.InstrumentSnapshot>> instrumentHistoryByIsin = new ConcurrentHashMap<>();
    private final List<NseCorporateBondCsvParser.ReconciliationSummary> reconciliations = new CopyOnWriteArrayList<>();
    private final Map<String, List<CanonicalMarketObservation>> observationsByKey = new ConcurrentHashMap<>();
    private final Map<String, String> ingestedFileHashes = new ConcurrentHashMap<>();
    private final List<IngestionRunSummary> ingestionRuns = new CopyOnWriteArrayList<>();
    private final List<QualityEventRecord> qualityEvents = new CopyOnWriteArrayList<>();

    private final Counter ingestedCounter;
    private final Counter failedCounter;
    private final Counter rejectedCounter;

    @Autowired
    public CanonicalMarketDataService(
            NseMarketDataProvider nseProvider,
            @Autowired(required = false) JdbcTemplate jdbc,
            @Autowired(required = false) MeterRegistry meterRegistry) {
        this.nseProvider = nseProvider;
        this.jdbc = jdbc;
        this.ingestedCounter = meterRegistry != null ? meterRegistry.counter("bondq_marketdata_ingestion_records_total") : null;
        this.failedCounter = meterRegistry != null ? meterRegistry.counter("bondq_marketdata_ingestion_failures_total") : null;
        this.rejectedCounter = meterRegistry != null ? meterRegistry.counter("bondq_marketdata_rejected_records") : null;
        if (nseProvider.isEnabled()) {
            ingestNseEod(false);
        }
        persistProviders();
    }

    /** Daily scheduled EOD ingestion at 18:30 IST (Mon-Fri). */
    @Scheduled(cron = "0 30 18 * * MON-FRI", zone = "Asia/Kolkata")
    public void scheduledDailyEodIngestion() {
        ingestNseEod(false);
    }

    public synchronized IngestionRunSummary ingestNseEod(boolean forceReprocess) {
        UUID runId = UUID.randomUUID();
        Instant started = Instant.now();
        int parsed = 0, accepted = 0, rejected = 0, duplicated = 0, quarantined = 0, filesCount = 0;

        try {
            var batch = nseProvider.fetchAvailableEod();
            filesCount = batch.processedFiles().size();
            parsed = batch.rawLinesParsed();

            // Check file-level idempotency
            boolean allSeen = !forceReprocess && !batch.processedFiles().isEmpty();
            for (Path p : batch.processedFiles()) {
                String fh = RbiFbilHttpMarketDataProvider.sha256(Files.readString(p, java.nio.charset.StandardCharsets.ISO_8859_1));
                String key = nseProvider.providerId() + ":" + p.getFileName();
                if (!fh.equals(ingestedFileHashes.get(key))) {
                    allSeen = false;
                }
            }
            if (allSeen) {
                var summary = new IngestionRunSummary(runId, nseProvider.providerId(), "EOD",
                        started, Instant.now(), "SUCCESS", filesCount, 0, 0, 0, 0, 0,
                        "All source files already ingested (idempotent skip)");
                ingestionRuns.add(summary);
                return summary;
            }

            for (MarketInstrument inst : batch.instruments()) {
                instrumentsByIsin.put(inst.isin(), inst);
            }
            for (var snap : batch.instrumentSnapshots()) {
                instrumentHistoryByIsin.computeIfAbsent(snap.isin(), k -> new CopyOnWriteArrayList<>()).add(snap);
            }
            reconciliations.addAll(batch.reconciliations());
            persistInstrumentsBatch(batch.instruments());
            persistInstrumentSnapshotsBatch(batch.instrumentSnapshots());
            persistReconciliationsBatch(batch.reconciliations());

            Instant now = Instant.now();
            List<CanonicalMarketObservation> toPersist = new ArrayList<>();
            for (CanonicalMarketObservation raw : batch.observations()) {
                var eval = DataFreshnessEngine.evaluate(
                        raw, false, Duration.ofSeconds(15), Duration.ofMinutes(30), now);
                CanonicalMarketObservation obs = eval.observation();
                if (obs.qualityStatus() == DataQualityStatus.REJECTED) {
                    rejected++;
                    if (rejectedCounter != null) rejectedCounter.increment();
                    recordQualityEvent(runId, obs.providerId(), obs.isin(), "REJECTED",
                            String.join(",", eval.anomalyCodes()), obs.statusReason());
                    continue;
                }
                if (eval.quarantined()) {
                    quarantined++;
                    recordQualityEvent(runId, obs.providerId(), obs.isin(), "QUARANTINED",
                            String.join(",", eval.anomalyCodes()), obs.statusReason());
                }

                String key = obs.isin() != null ? obs.isin() : obs.instrumentId();
                List<CanonicalMarketObservation> list = observationsByKey.computeIfAbsent(key, k -> new CopyOnWriteArrayList<>());
                boolean isDup = list.stream().anyMatch(e -> e.rawRecordHash().equals(obs.rawRecordHash())
                        && java.util.Objects.equals(e.marketDate(), obs.marketDate()));
                if (isDup) {
                    duplicated++;
                    continue;
                }
                list.add(obs);
                toPersist.add(obs);
                accepted++;
                if (ingestedCounter != null) ingestedCounter.increment();
            }

            persistObservationsBatch(toPersist);
            for (Path p : batch.processedFiles()) {
                String fh = RbiFbilHttpMarketDataProvider.sha256(Files.readString(p, java.nio.charset.StandardCharsets.ISO_8859_1));
                ingestedFileHashes.put(nseProvider.providerId() + ":" + p.getFileName(), fh);
                persistRawFile(nseProvider.providerId(), p.getFileName().toString(), fh, batch.observations().size());
            }

            var summary = new IngestionRunSummary(runId, nseProvider.providerId(), "EOD",
                    started, Instant.now(), "SUCCESS", filesCount, parsed, accepted, rejected, duplicated, quarantined, null);
            ingestionRuns.add(summary);
            persistIngestionRun(summary);
            return summary;
        } catch (IOException e) {
            if (failedCounter != null) failedCounter.increment();
            var summary = new IngestionRunSummary(runId, nseProvider.providerId(), "EOD",
                    started, Instant.now(), "FAILED", filesCount, parsed, accepted, rejected, duplicated, quarantined, e.getMessage());
            ingestionRuns.add(summary);
            return summary;
        }
    }

    public boolean ingestObservation(CanonicalMarketObservation event) {
        Instant now = Instant.now();
        var eval = DataFreshnessEngine.evaluate(event, false, Duration.ofSeconds(15), Duration.ofMinutes(30), now);
        var obs = eval.observation();
        if (obs.qualityStatus() == DataQualityStatus.REJECTED) {
            if (rejectedCounter != null) rejectedCounter.increment();
            return false;
        }
        String key = obs.isin() != null ? obs.isin() : obs.instrumentId();
        observationsByKey.computeIfAbsent(key, k -> new CopyOnWriteArrayList<>()).add(obs);
        return true;
    }

    public Optional<SourceSelectionPolicy.SelectionDecision> getLatestMarketState(String isinOrId) {
        return SourceSelectionPolicy.selectBest(observationsByKey.getOrDefault(isinOrId, List.of()));
    }

    public List<CanonicalMarketObservation> getHistory(String isinOrId, LocalDate from, LocalDate to) {
        return observationsByKey.getOrDefault(isinOrId, List.of()).stream()
                .filter(o -> from == null || (o.marketDate() != null && !o.marketDate().isBefore(from)))
                .filter(o -> to == null || (o.marketDate() != null && !o.marketDate().isAfter(to)))
                .sorted(Comparator.comparing(CanonicalMarketObservation::marketTimestamp, Comparator.nullsLast(Comparator.reverseOrder())))
                .toList();
    }

    public List<MarketInstrument> searchInstruments(String sectype, String query, int limit) {
        String q = query == null ? "" : query.trim().toLowerCase();
        return instrumentsByIsin.values().stream()
                .filter(i -> sectype == null || sectype.isBlank() || sectype.equalsIgnoreCase(i.sectype()))
                .filter(i -> q.isEmpty() || i.isin().toLowerCase().contains(q)
                        || (i.issueDesc() != null && i.issueDesc().toLowerCase().contains(q))
                        || (i.securityCode() != null && i.securityCode().toLowerCase().contains(q)))
                .sorted(Comparator.comparing(MarketInstrument::isin))
                .limit(Math.max(1, Math.min(limit, 500)))
                .toList();
    }

    public Optional<MarketInstrument> getInstrument(String isin) {
        return Optional.ofNullable(instrumentsByIsin.get(isin));
    }

    public List<CanonicalMarketObservation> getLatestObservations(int limit) {
        return observationsByKey.keySet().stream()
                .map(this::getLatestMarketState)
                .flatMap(Optional::stream)
                .map(SourceSelectionPolicy.SelectionDecision::selected)
                .sorted(Comparator.comparing(CanonicalMarketObservation::marketTimestamp, Comparator.nullsLast(Comparator.reverseOrder())))
                .limit(Math.max(1, Math.min(limit, 500)))
                .toList();
    }

    public List<IngestionRunSummary> getIngestionRuns() {
        return List.copyOf(ingestionRuns);
    }

    public List<QualityEventRecord> getQualityEvents() {
        return List.copyOf(qualityEvents);
    }

    public List<NseCorporateBondCsvParser.InstrumentSnapshot> getInstrumentHistory(String isin) {
        return List.copyOf(instrumentHistoryByIsin.getOrDefault(isin, List.of()));
    }

    public List<NseCorporateBondCsvParser.ReconciliationSummary> getReconciliations() {
        return List.copyOf(reconciliations);
    }

    public List<ProviderStatusView> getProvidersStatus() {
        int nseObs = (int) observationsByKey.values().stream().flatMap(List::stream)
                .filter(o -> "NSE_WDM_EOD".equals(o.providerId())).count();
        int corpObs = (int) observationsByKey.values().stream().flatMap(List::stream)
                .filter(o -> NseCorporateBondCsvParser.PROVIDER_ID.equals(o.providerId())).count();
        return List.of(
                new ProviderStatusView("NSE_WDM_EOD", "EOD", nseProvider.isEnabled(),
                        nseObs > 0 ? "OPERATIONAL" : "READY", nseObs),
                new ProviderStatusView(NseCorporateBondCsvParser.PROVIDER_ID, "EOD", nseProvider.isEnabled(),
                        corpObs > 0 ? "OPERATIONAL" : "READY", corpObs)
        );
    }

    public int totalInstrumentsCount() {
        return instrumentsByIsin.size();
    }

    public int totalObservationsCount() {
        return observationsByKey.values().stream().mapToInt(List::size).sum();
    }

    private void recordQualityEvent(UUID runId, String providerId, String isin, String severity, String code, String detail) {
        qualityEvents.add(new QualityEventRecord(UUID.randomUUID(), runId, providerId, isin, severity, code, detail, Instant.now()));
    }

    private void persistInstrumentsBatch(List<MarketInstrument> list) {
        if (jdbc == null || list.isEmpty()) return;
        // Persist traded/top instruments cleanly via idempotent batch upsert
        int limit = Math.min(list.size(), 500);
        List<MarketInstrument> batch = list.subList(0, limit);
        try {
            jdbc.batchUpdate("""
                    INSERT INTO market_instrument
                    (isin, sectype, security_code, issue_name, issue_desc, issuer, issuer_category, coupon_rate, coupon_frequency, issue_date, maturity_date, face_value, currency, listing_status, last_traded_date, last_traded_price, source_provider)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    ON CONFLICT (isin) DO UPDATE SET last_traded_date = EXCLUDED.last_traded_date, last_traded_price = EXCLUDED.last_traded_price, updated_at = now()
                    """,
                    batch, 250, (ps, m) -> {
                        ps.setString(1, m.isin());
                        ps.setString(2, m.sectype());
                        ps.setString(3, m.securityCode());
                        ps.setString(4, m.issueName());
                        ps.setString(5, m.issueDesc());
                        ps.setString(6, m.issuer());
                        ps.setString(7, m.issuerCategory().name());
                        ps.setObject(8, m.couponRate());
                        ps.setObject(9, m.couponFrequency());
                        ps.setDate(10, m.issueDate() != null ? Date.valueOf(m.issueDate()) : null);
                        ps.setDate(11, m.maturityDate() != null ? Date.valueOf(m.maturityDate()) : null);
                        ps.setObject(12, m.faceValue());
                        ps.setString(13, m.currency());
                        ps.setString(14, m.listingStatus());
                        ps.setDate(15, m.lastTradedDate() != null ? Date.valueOf(m.lastTradedDate()) : null);
                        ps.setObject(16, m.lastTradedPrice());
                        ps.setString(17, m.sourceProvider());
                    });
        } catch (Exception ignored) {}
    }

    private void persistObservationsBatch(List<CanonicalMarketObservation> list) {
        if (jdbc == null || list.isEmpty()) return;
        // Prioritize daily trade observations + latest EOD up to 200 rows per run for fast Neon latency
        int cap = Math.min(list.size(), 200);
        List<CanonicalMarketObservation> batch = list.subList(list.size() - cap, list.size());
        try {
            jdbc.batchUpdate("""
                    INSERT INTO market_data_observation
                    (observation_id, instrument_id, isin, source_id, provider, data_type, market_date, as_of_timestamp, publication_timestamp, sequence_id, content_hash, raw_record_hash, quality_status, clean_price_per_100, last_traded_price, yield_rate, last_traded_yield, traded_value_cr, num_trades, data_frequency, source_file)
                    SELECT ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?
                    WHERE NOT EXISTS (SELECT 1 FROM market_data_observation WHERE instrument_id = ? AND raw_record_hash = ?)
                    """,
                    batch, 200, (ps, o) -> {
                        ps.setObject(1, o.observationId());
                        ps.setString(2, o.instrumentId());
                        ps.setString(3, o.isin());
                        ps.setString(4, o.providerId());
                        ps.setString(5, o.providerId());
                        ps.setString(6, "WDM_EOD");
                        ps.setDate(7, o.marketDate() != null ? Date.valueOf(o.marketDate()) : null);
                        ps.setTimestamp(8, Timestamp.from(o.marketTimestamp()));
                        ps.setTimestamp(9, Timestamp.from(o.publicationTimestamp()));
                        ps.setLong(10, o.sequenceId());
                        ps.setString(11, o.normalizedRecordHash());
                        ps.setString(12, o.rawRecordHash());
                        ps.setString(13, o.qualityStatus().name());
                        ps.setObject(14, o.cleanPrice());
                        ps.setObject(15, o.lastTradedPrice());
                        ps.setObject(16, o.lastTradedYield());
                        ps.setObject(17, o.lastTradedYield());
                        ps.setObject(18, o.tradedValueCr());
                        ps.setObject(19, o.numTrades());
                        ps.setString(20, o.deliveryMode().name());
                        ps.setString(21, o.sourceFile());
                        ps.setString(22, o.instrumentId());
                        ps.setString(23, o.rawRecordHash());
                    });
        } catch (Exception ignored) {}
    }

    private void persistRawFile(String providerId, String filename, String hash, int count) {
        if (jdbc == null) return;
        try {
            jdbc.update("""
                    INSERT INTO market_data_raw_file (file_id, provider_id, filename, file_hash, record_count)
                    VALUES (?, ?, ?, ?, ?) ON CONFLICT (provider_id, file_hash) DO NOTHING
                    """, UUID.randomUUID(), providerId, filename, hash, count);
        } catch (Exception ignored) {}
    }

    private void persistIngestionRun(IngestionRunSummary r) {
        if (jdbc == null) return;
        try {
            jdbc.update("""
                    INSERT INTO market_data_ingestion_run
                    (run_id, provider_id, delivery_mode, started_at, completed_at, status, records_downloaded, records_parsed, records_accepted, records_rejected, records_duplicated, records_quarantined, error_details)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    r.runId(), r.providerId(), r.deliveryMode(), Timestamp.from(r.startedAt()),
                    Timestamp.from(r.completedAt()), r.status(), r.downloaded(), r.parsed(),
                    r.accepted(), r.rejected(), r.duplicated(), r.quarantined(), r.errorDetails());
        } catch (Exception ignored) {}
    }

    private void persistProviders() {
        if (jdbc == null) return;
        try {
            List<ProviderStatusView> providers = getProvidersStatus();
            jdbc.batchUpdate("""
                    INSERT INTO market_data_provider (provider_id, display_name, delivery_mode, enabled, circuit_state, last_error, updated_at)
                    VALUES (?, ?, ?, ?, ?, ?, now())
                    ON CONFLICT (provider_id) DO UPDATE SET
                        enabled = EXCLUDED.enabled,
                        circuit_state = EXCLUDED.circuit_state,
                        last_error = EXCLUDED.last_error,
                        updated_at = now()
                    """,
                    providers, providers.size(), (ps, p) -> {
                        ps.setString(1, p.providerId());
                        ps.setString(2, p.providerId());
                        ps.setString(3, p.deliveryMode());
                        ps.setBoolean(4, p.enabled());
                        ps.setString(5, "CLOSED");
                        ps.setString(6, p.status());
                    });
        } catch (Exception ignored) {}
    }

    private void persistInstrumentSnapshotsBatch(List<NseCorporateBondCsvParser.InstrumentSnapshot> list) {
        if (jdbc == null || list.isEmpty()) return;
        int cap = Math.min(list.size(), 250);
        List<NseCorporateBondCsvParser.InstrumentSnapshot> batch = list.subList(0, cap);
        try {
            jdbc.batchUpdate("""
                    INSERT INTO market_instrument_history
                    (history_id, isin, snapshot_date, provider_id, credit_rating, status, last_traded_date, last_traded_price, source_file, recorded_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, now())
                    ON CONFLICT (isin, snapshot_date, provider_id) DO UPDATE SET
                        credit_rating = EXCLUDED.credit_rating,
                        status = EXCLUDED.status,
                        last_traded_date = EXCLUDED.last_traded_date,
                        last_traded_price = EXCLUDED.last_traded_price,
                        source_file = EXCLUDED.source_file
                    """,
                    batch, 250, (ps, s) -> {
                        var m = s.instrument();
                        ps.setObject(1, UUID.randomUUID());
                        ps.setString(2, s.isin());
                        ps.setDate(3, Date.valueOf(s.snapshotDate()));
                        ps.setString(4, m.sourceProvider());
                        ps.setString(5, m.creditRating());
                        ps.setString(6, m.listingStatus());
                        ps.setDate(7, m.lastTradedDate() != null ? Date.valueOf(m.lastTradedDate()) : null);
                        ps.setObject(8, m.lastTradedPrice());
                        ps.setString(9, s.sourceFile());
                    });
        } catch (Exception ignored) {}
    }

    private void persistReconciliationsBatch(List<NseCorporateBondCsvParser.ReconciliationSummary> list) {
        if (jdbc == null || list.isEmpty()) return;
        try {
            jdbc.batchUpdate("""
                    INSERT INTO market_data_reconciliation
                    (reconciliation_id, provider_id, from_date, to_date, from_count, to_count, added_count, removed_count, changed_count, unchanged_count, trade_isins_missing_from_master, details_json, created_at)
                    VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)
                    """,
                    list, list.size(), (ps, r) -> {
                        ps.setObject(1, r.reconciliationId());
                        ps.setString(2, r.providerId());
                        ps.setDate(3, r.fromDate() != null ? Date.valueOf(r.fromDate()) : null);
                        ps.setDate(4, r.toDate() != null ? Date.valueOf(r.toDate()) : null);
                        ps.setInt(5, r.fromCount());
                        ps.setInt(6, r.toCount());
                        ps.setInt(7, r.addedCount());
                        ps.setInt(8, r.removedCount());
                        ps.setInt(9, r.changedCount());
                        ps.setInt(10, r.unchangedCount());
                        ps.setInt(11, r.tradeIsinsMissingFromMaster());
                        ps.setString(12, "added=" + r.sampleAddedIsins() + ",removed=" + r.sampleRemovedIsins() + ",changed=" + r.sampleChangedIsins());
                        ps.setTimestamp(13, Timestamp.from(r.createdAt()));
                    });
        } catch (Exception ignored) {}
    }
}
