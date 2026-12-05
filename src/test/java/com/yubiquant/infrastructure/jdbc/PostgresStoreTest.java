package com.yubiquant.infrastructure.jdbc;

import com.yubiquant.application.ReplayService;
import com.yubiquant.application.ValuationService;
import com.yubiquant.application.ValuationStore;
import com.yubiquant.application.model.Requests.PriceRequest;
import com.yubiquant.application.model.Responses.PriceResponse;
import com.yubiquant.engine.daycount.DayCountConvention;
import com.yubiquant.engine.instrument.BondTerms;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.testcontainers.containers.PostgreSQLContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Runs only in the CI "postgres" job (tag excluded by default): migration, append-only trigger, replay from DB. */
@Tag("postgres")
@Testcontainers
@ActiveProfiles("postgres")
@SpringBootTest
class PostgresStoreTest {
    @Container
    static final PostgreSQLContainer<?> PG = new PostgreSQLContainer<>("postgres:16-alpine");

    @DynamicPropertySource
    static void props(DynamicPropertyRegistry r) {
        r.add("spring.datasource.url", PG::getJdbcUrl);
        r.add("spring.datasource.username", PG::getUsername);
        r.add("spring.datasource.password", PG::getPassword);
    }

    @Autowired ValuationService valuations;
    @Autowired ReplayService replay;
    @Autowired ValuationStore store;
    @Autowired JdbcTemplate jdbc;

    @Test
    void appendOnlyRoundTripAndReplay() {
        BondTerms t = BondTerms.fixed("PG-1", 0.07, 2, LocalDate.of(2024, 1, 15), LocalDate.of(2031, 1, 15), DayCountConvention.ACT_ACT_ICMA);
        PriceResponse p = valuations.price(new PriceRequest(t, LocalDate.of(2026, 12, 7), 0.068, null));
        assertThat(store.findById(p.valuationId())).isPresent();
        assertThat(replay.replay(p.valuationId()).match()).isTrue();
        assertThatThrownBy(() -> jdbc.update("UPDATE valuation SET output_hash = 'x' WHERE id = ?", p.valuationId()))
                .hasMessageContaining("append-only");
        assertThatThrownBy(() -> jdbc.update("DELETE FROM valuation WHERE id = ?", p.valuationId()))
                .hasMessageContaining("append-only");
    }
}
