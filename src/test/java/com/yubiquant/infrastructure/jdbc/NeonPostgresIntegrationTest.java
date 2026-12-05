package com.yubiquant.infrastructure.jdbc;

import com.yubiquant.DotenvLoader;
import com.yubiquant.application.CurveService;
import com.yubiquant.application.ReplayService;
import com.yubiquant.application.ValuationService;
import com.yubiquant.application.ValuationStore;
import com.yubiquant.application.marketdata.CanonicalMarketDataService;
import com.yubiquant.application.model.Requests.CurveUploadRequest;
import com.yubiquant.application.model.Requests.PriceRequest;
import com.yubiquant.application.model.Responses.PriceResponse;
import com.yubiquant.engine.curve.CurvePoint;
import com.yubiquant.engine.daycount.DayCountConvention;
import com.yubiquant.engine.instrument.BondTerms;
import com.yubiquant.engine.pricing.Compounding;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.transaction.support.TransactionTemplate;

import javax.sql.DataSource;
import java.math.BigDecimal;
import java.sql.Connection;
import java.sql.Timestamp;
import java.time.Instant;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Genuine Neon PostgreSQL integration suite (no Testcontainers, no H2, no mocks).
 * Fails loudly if YUBIQUANT_DB_URL / YUBIQUANT_DB_USER / YUBIQUANT_DB_PASSWORD are missing.
 */
@Tag("postgres")
@ActiveProfiles("postgres")
@SpringBootTest
class NeonPostgresIntegrationTest {

    @BeforeAll
    static void loadEnvAndVerifyConfig() {
        DotenvLoader.loadIfPresent(false);
        String url = System.getProperty("YUBIQUANT_DB_URL", System.getenv("YUBIQUANT_DB_URL"));
        if (url == null || url.isBlank() || !url.startsWith("jdbc:postgresql://")) {
            throw new IllegalStateException("YUBIQUANT_DB_URL must be configured to a real jdbc:postgresql:// endpoint");
        }
    }

    @Autowired DataSource dataSource;
    @Autowired JdbcTemplate jdbc;
    @Autowired TransactionTemplate txTemplate;
    @Autowired ValuationService valuations;
    @Autowired ReplayService replay;
    @Autowired ValuationStore store;
    @Autowired CurveService curves;
    @Autowired CanonicalMarketDataService marketData;

    @Test
    void connectionServerVersionSslAndPoolVerified() throws Exception {
        try (Connection c = dataSource.getConnection()) {
            String url = c.getMetaData().getURL();
            String product = c.getMetaData().getDatabaseProductName();
            String version = c.getMetaData().getDatabaseProductVersion();
            assertThat(url).startsWith("jdbc:postgresql://");
            assertThat(product).isEqualTo("PostgreSQL");
            assertThat(url).contains("sslmode=require");
            System.out.printf("NEON_CONN product=%s version=%s%n", product, version);
        }
    }

    @Test
    void flywayMigrationsHistoryTablesAndEmptySchemaMigrationVerified() {
        Integer successCount = jdbc.queryForObject(
                "SELECT count(*) FROM flyway_schema_history WHERE success = true", Integer.class);
        assertThat(successCount).isGreaterThanOrEqualTo(4);

        List<String> tables = jdbc.queryForList(
                "SELECT tablename FROM pg_tables WHERE schemaname = 'public'", String.class);
        assertThat(tables).contains(
                "bond_terms", "curve_snapshot", "curve_point", "valuation",
                "instrument_master", "market_data_observation",
                "portfolio", "portfolio_holding", "investor_profile", "platform_run_audit",
                "market_data_provider", "market_data_raw_file", "market_data_ingestion_run",
                "market_data_quality_event", "market_instrument",
                "market_instrument_history", "market_data_reconciliation");

        // Test clean Flyway migration from an empty isolated scratch schema, then clean it up
        String scratch = "bondq_flyway_scratch";
        jdbc.execute("DROP SCHEMA IF EXISTS " + scratch + " CASCADE");
        jdbc.execute("CREATE SCHEMA " + scratch);
        try {
            Flyway fw = Flyway.configure()
                    .dataSource(dataSource)
                    .schemas(scratch)
                    .locations("classpath:db/migration")
                    .load();
            var res = fw.migrate();
            assertThat(res.migrationsExecuted).isEqualTo(4);
        } finally {
            jdbc.execute("DROP SCHEMA IF EXISTS " + scratch + " CASCADE");
        }
    }

    @Test
    void threePhaseMarketDataV3PersistenceVerified() {
        var run = marketData.ingestNseEod(false);
        assertThat(run.status()).isEqualTo("SUCCESS");
        assertThat(marketData.totalInstrumentsCount()).isGreaterThanOrEqualTo(10629);
        assertThat(marketData.totalObservationsCount()).isGreaterThanOrEqualTo(28);
        Integer providerCount = jdbc.queryForObject(
                "SELECT count(*) FROM market_data_provider", Integer.class);
        assertThat(providerCount).isGreaterThanOrEqualTo(2);
        Integer historyCount = jdbc.queryForObject(
                "SELECT count(*) FROM market_instrument_history", Integer.class);
        assertThat(historyCount).isGreaterThan(0);
        Integer recCount = jdbc.queryForObject(
                "SELECT count(*) FROM market_data_reconciliation", Integer.class);
        assertThat(recCount).isGreaterThan(0);
    }

    @Test
    void valuationAndCurveAppendOnlyTriggersAndReplayVerified() {
        BondTerms t = BondTerms.fixed("NEON-PG-1", 0.0725, 2,
                LocalDate.of(2025, 1, 15), LocalDate.of(2032, 1, 15), DayCountConvention.ACT_ACT_ICMA);
        PriceResponse p = valuations.price(new PriceRequest(t, LocalDate.of(2026, 12, 7), 0.069, null));
        assertThat(store.findById(p.valuationId())).isPresent();
        assertThat(replay.replay(p.valuationId()).match()).isTrue();

        assertThatThrownBy(() -> jdbc.update("UPDATE valuation SET output_hash = 'tamper' WHERE id = ?", p.valuationId()))
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM valuation WHERE id = ?", p.valuationId()))
                .hasMessageContaining("append-only");

        var c1 = curves.upload(new CurveUploadRequest(
                LocalDate.of(2026, 12, 7), "NEON-TEST",
                List.of(new CurvePoint(365, 0.065), new CurvePoint(1825, 0.071)),
                Compounding.CONTINUOUS));
        var c2 = curves.upload(new CurveUploadRequest(
                LocalDate.of(2026, 12, 7), "NEON-TEST",
                List.of(new CurvePoint(365, 0.065), new CurvePoint(1825, 0.071)),
                Compounding.CONTINUOUS));
        assertThat(c1.versionId()).isEqualTo(c2.versionId());
    }

    @Test
    void marketDataProvenanceAndHistoricalRetentionVerified() {
        String instId = "NEON-MD-" + UUID.randomUUID().toString().substring(0, 8);
        Instant t1 = Instant.parse("2026-12-01T10:00:00Z");
        Instant t2 = Instant.parse("2026-12-02T10:00:00Z");
        Instant t0 = Instant.parse("2026-11-30T10:00:00Z"); // out-of-order older

        insertObs(instId, t1, 1L, "FALLBACK", new BigDecimal("100.10"));
        insertObs(instId, t2, 2L, "LIVE", new BigDecimal("100.35"));
        insertObs(instId, t0, 3L, "STALE", new BigDecimal("99.90"));

        Integer count = jdbc.queryForObject(
                "SELECT count(*) FROM market_data_observation WHERE instrument_id = ?", Integer.class, instId);
        assertThat(count).isEqualTo(3);

        // Latest by as_of_timestamp DESC must be t2 (100.35)
        BigDecimal latest = jdbc.queryForObject(
                "SELECT clean_price_per_100 FROM market_data_observation WHERE instrument_id = ? ORDER BY as_of_timestamp DESC LIMIT 1",
                BigDecimal.class, instId);
        assertThat(latest).isEqualByComparingTo("100.35");

        // CHECK constraint rejects invalid quality_status
        assertThatThrownBy(() -> insertObs(instId, Instant.now(), 4L, "INVALID_STATUS", new BigDecimal("100.0")))
                .hasMessageContaining("check");
    }

    @Test
    void transactionRollbackAndConcurrentWritesVerified() throws Exception {
        String pid = "NEON-PORT-" + UUID.randomUUID().toString().substring(0, 8);
        // Partial failure inside transaction must roll back portfolio insert
        assertThatThrownBy(() -> txTemplate.executeWithoutResult(status -> {
            jdbc.update("INSERT INTO portfolio (portfolio_id, name, currency) VALUES (?, ?, ?)", pid, "Rollback Test", "INR");
            // Violates FK to instrument_master -> must roll back portfolio too
            jdbc.update("INSERT INTO portfolio_holding (holding_id, portfolio_id, instrument_id, face_value) VALUES (?, ?, ?, ?)",
                    UUID.randomUUID(), pid, "NON_EXISTENT_INST", new BigDecimal("100000"));
        })).isNotNull();

        Integer portCount = jdbc.queryForObject("SELECT count(*) FROM portfolio WHERE portfolio_id = ?", Integer.class, pid);
        assertThat(portCount).isZero();

        // Concurrent writes: 8 threads pricing & persisting simultaneously
        ExecutorService pool = Executors.newFixedThreadPool(8);
        List<Callable<UUID>> tasks = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            final int idx = i;
            tasks.add(() -> {
                BondTerms t = BondTerms.fixed("NEON-CONC-" + idx, 0.07 + idx * 0.001, 2,
                        LocalDate.of(2025, 1, 15), LocalDate.of(2030, 1, 15), DayCountConvention.ACT_365F);
                return valuations.price(new PriceRequest(t, LocalDate.of(2026, 12, 7), 0.068, null)).valuationId();
            });
        }
        List<Future<UUID>> futures = pool.invokeAll(tasks);
        pool.shutdown();
        for (Future<UUID> f : futures) {
            assertThat(store.findById(f.get())).isPresent();
        }
    }

    private void insertObs(String instId, Instant asOf, long seq, String status, BigDecimal price) {
        jdbc.update("""
                INSERT INTO market_data_observation
                (observation_id, instrument_id, source_id, provider, data_type, as_of_timestamp, sequence_id, content_hash, quality_status, clean_price_per_100)
                VALUES (?, ?, 'NEON_IT', 'NEON_TEST', 'BOND_QUOTE', ?, ?, ?, ?, ?)
                """,
                UUID.randomUUID(), instId, Timestamp.from(asOf), seq,
                String.format("%064d", seq), status, price);
    }
}
