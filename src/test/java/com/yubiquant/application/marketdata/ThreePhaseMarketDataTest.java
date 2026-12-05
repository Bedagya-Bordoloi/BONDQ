package com.yubiquant.application.marketdata;

import com.yubiquant.application.marketdata.eod.NseMarketDataProvider;
import com.yubiquant.engine.calendar.WeekendOnlyCalendar;
import com.yubiquant.engine.cashflow.CashFlowGenerator;
import com.yubiquant.engine.daycount.DayCountConvention;
import com.yubiquant.engine.instrument.Bond;
import com.yubiquant.engine.instrument.BondTerms;
import com.yubiquant.engine.marketdata.CanonicalMarketObservation;
import com.yubiquant.engine.marketdata.DataFreshnessEngine;
import com.yubiquant.engine.marketdata.DataQualityStatus;
import com.yubiquant.engine.marketdata.DeliveryMode;
import com.yubiquant.engine.marketdata.MarketInstrument;
import com.yubiquant.engine.marketdata.SourceSelectionPolicy;
import com.yubiquant.engine.pricing.Compounding;
import com.yubiquant.engine.pricing.PriceFromYield;
import com.yubiquant.engine.pricing.PricingContext;
import com.yubiquant.engine.pricing.YieldSolver;
import com.yubiquant.engine.trace.CalculationTrace;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

class ThreePhaseMarketDataTest {

    @Test
    void phase1_ingestsRealNseWdmArchivesAndPricesThroughEngine() throws Exception {
        var service = new CanonicalMarketDataService(
                new NseMarketDataProvider("datasets/nse", true),
                null, null);

        // 10,629 real instruments from wdmlist_04122026.zip
        assertThat(service.totalInstrumentsCount()).isGreaterThanOrEqualTo(10_000);
        assertThat(service.totalObservationsCount()).isGreaterThan(1_000);

        // Idempotent second run skips already ingested files
        var run2 = service.ingestNseEod(false);
        assertThat(run2.accepted()).isZero();
        assertThat(run2.errorDetails()).contains("already ingested");

        // Verify real GOI 7.95% 2032 ISIN IN0020020106 is present and classified as EOD (never LIVE)
        MarketInstrument goi = service.getInstrument("IN0020020106").orElseThrow();
        var decision = service.getLatestMarketState("IN0020020106").orElseThrow();
        assertThat(decision.selected().qualityStatus()).isEqualTo(DataQualityStatus.EOD);

        // Feed genuine EOD price directly into BONDQ pricing engine
        BondTerms terms = BondTerms.fixed("IN0020020106", goi.couponRate().doubleValue(),
                goi.couponFrequency(), goi.issueDate(), goi.maturityDate(), DayCountConvention.ACT_365F);
        LocalDate settle = decision.selected().marketDate().plusDays(1);
        PricingContext ctx = PricingContext.build(terms,
                CashFlowGenerator.generate(Bond.of(terms), WeekendOnlyCalendar.INSTANCE), settle);
        double y = YieldSolver.solve(ctx, decision.selected().lastTradedPrice(),
                YieldSolver.PriceType.CLEAN, Compounding.PERIODIC, new CalculationTrace()).yield();
        var price = PriceFromYield.price(ctx, y, Compounding.PERIODIC, new CalculationTrace());
        assertThat(price.dirty()).isEqualByComparingTo(price.clean().add(price.accrued()));
    }

    @Test
    void sourceSelectionPriorityAndFreshnessRulesHold() {
        Instant now = Instant.now();
        var eod = obs("IN0020020106", DeliveryMode.EOD, now.minus(Duration.ofHours(2)), 1L, "103.00")
                .withStatus(DataQualityStatus.EOD, "EOD");
        var delayed = obs("IN0020020106", DeliveryMode.INTRADAY, now.minus(Duration.ofMinutes(15)), 2L, "103.15")
                .withStatus(DataQualityStatus.DELAYED, "DELAYED");
        var fallback = obs("IN0020020106", DeliveryMode.EOD, now, 3L, "100.00")
                .withStatus(DataQualityStatus.FALLBACK, "FALLBACK");

        // Even though fallback has newer timestamp, DELAYED > EOD > FALLBACK
        var best = SourceSelectionPolicy.selectBest(List.of(fallback, eod, delayed)).orElseThrow();
        assertThat(best.selected().qualityStatus()).isEqualTo(DataQualityStatus.DELAYED);

        // Invalid negative volume is REJECTED by DataFreshnessEngine
        var bad = new CanonicalMarketObservation(
                UUID.randomUUID(), "IN0020020106", "IN0020020106", "NSE_WDM_EOD", DeliveryMode.EOD,
                LocalDate.now(), now, now, now, null, null, null, null, null, null,
                new BigDecimal("100.0"), null, new BigDecimal("-5.0"), 1, null, null, null, "INR",
                DataQualityStatus.EOD, "", "f", "r", "h", "h", 1L);
        var badRes = DataFreshnessEngine.evaluate(bad, false, Duration.ofSeconds(15), Duration.ofMinutes(30), now);
        assertThat(badRes.observation().qualityStatus()).isEqualTo(DataQualityStatus.REJECTED);
    }

    @Test
    void phase1_ingestsCorporateBondReportsAndReconcilesDates() throws Exception {
        var service = new CanonicalMarketDataService(
                new NseMarketDataProvider("datasets/nse", true),
                null, null);

        // Corporate bond trades from cbm_trd20261203.csv & cbm_trd20261204.csv (ISIN trimmed, Rs. Lacs -> Rs. Cr)
        var dec03Trade = service.getHistory("INE556F08LA4", LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 3));
        assertThat(dec03Trade).isNotEmpty();
        assertThat(dec03Trade.get(0).lastTradedPrice()).isEqualByComparingTo("96.8922");
        assertThat(dec03Trade.get(0).tradedValueCr()).isEqualByComparingTo("50.000000");
        assertThat(dec03Trade.get(0).qualityStatus()).isEqualTo(DataQualityStatus.EOD);

        var dec04Trade = service.getHistory("INE583D07695", LocalDate.of(2026, 12, 4), LocalDate.of(2026, 12, 4));
        assertThat(dec04Trade).isNotEmpty();
        assertThat(dec04Trade.get(0).lastTradedPrice()).isEqualByComparingTo("99.0687");

        // Historical instrument-master snapshots preserved for both 03-Dec and 04-Dec
        var hist = service.getInstrumentHistory("INE0H7R07058");
        assertThat(hist).hasSize(2);
        assertThat(hist).extracting(s -> s.snapshotDate())
                .containsExactlyInAnyOrder(LocalDate.of(2026, 12, 3), LocalDate.of(2026, 12, 4));

        // Date-to-date reconciliation (03-Dec-2026 -> 04-Dec-2026)
        assertThat(service.getReconciliations()).hasSize(1);
        var rec = service.getReconciliations().get(0);
        assertThat(rec.fromDate()).isEqualTo(LocalDate.of(2026, 12, 3));
        assertThat(rec.toDate()).isEqualTo(LocalDate.of(2026, 12, 4));
        assertThat(rec.addedCount()).isEqualTo(18);
        assertThat(rec.removedCount()).isEqualTo(27);
        assertThat(rec.changedCount()).isEqualTo(13);

        // Corporate bond provider registered and OPERATIONAL
        assertThat(service.getProvidersStatus())
                .anyMatch(p -> "NSE_CORP_BOND_EOD".equals(p.providerId())
                        && "OPERATIONAL".equals(p.status())
                        && p.observationCount() > 1_000);
    }

    private static CanonicalMarketObservation obs(String isin, DeliveryMode mode, Instant ts, long seq, String price) {
        return new CanonicalMarketObservation(
                UUID.randomUUID(), isin, isin, "TEST_PROV", mode,
                LocalDate.of(2026, 12, 4), ts, ts, ts,
                null, null, null, null, null, null,
                new BigDecimal(price), null, null, 1, new BigDecimal(price), null, null, "INR",
                DataQualityStatus.EOD, "", "src", "rec-" + seq, "hash-" + seq, "hash-" + seq, seq);
    }
}
