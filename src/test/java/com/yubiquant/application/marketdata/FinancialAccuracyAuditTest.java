package com.yubiquant.application.marketdata;

import com.yubiquant.application.marketdata.eod.NseCorporateBondCsvParser;
import com.yubiquant.application.marketdata.eod.NseMarketDataProvider;
import com.yubiquant.application.marketdata.eod.NseWdmZipParser;
import com.yubiquant.engine.calendar.WeekendOnlyCalendar;
import com.yubiquant.engine.cashflow.CashFlowGenerator;
import com.yubiquant.engine.daycount.DayCountConvention;
import com.yubiquant.engine.instrument.Bond;
import com.yubiquant.engine.instrument.BondTerms;
import com.yubiquant.engine.marketdata.CanonicalMarketObservation;
import com.yubiquant.engine.marketdata.MarketInstrument;
import com.yubiquant.engine.pricing.Compounding;
import com.yubiquant.engine.pricing.PriceFromYield;
import com.yubiquant.engine.pricing.PricingContext;
import com.yubiquant.engine.risk.RiskCalculator;
import com.yubiquant.engine.trace.CalculationTrace;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

class FinancialAccuracyAuditTest {

    @Test
    void auditCorporateAndWdmTradesAgainstEngine() throws Exception {
        var provider = new NseMarketDataProvider("datasets/nse", true);
        var batch = provider.fetchAvailableEod();

        Map<String, MarketInstrument> master = new LinkedHashMap<>();
        for (MarketInstrument mi : batch.instruments()) {
            master.put(mi.isin(), mi);
        }

        // Corporate bond daily trades (cbm_trd20261203.csv + cbm_trd20261204.csv)
        List<CanonicalMarketObservation> corpTrades = new ArrayList<>();
        corpTrades.addAll(NseCorporateBondCsvParser.parseCorporateBondTrades(Path.of("datasets/nse/cbm_trd20261203.csv")).observations());
        corpTrades.addAll(NseCorporateBondCsvParser.parseCorporateBondTrades(Path.of("datasets/nse/cbm_trd20261204.csv")).observations());

        var corpReport = FinancialAccuracyAuditService.auditObservations(corpTrades, master, 1);

        // WDM daily trades (dly03122026.zip + dly04122026.zip)
        List<MarketInstrument> wdmMaster = NseWdmZipParser.parseWdmListZip(Path.of("datasets/nse/wdmlist_04122026.zip")).instruments();
        List<CanonicalMarketObservation> wdmTrades = new ArrayList<>();
        wdmTrades.addAll(NseWdmZipParser.parseDailyTradesZip(Path.of("datasets/nse/dly03122026.zip"), wdmMaster).observations());
        wdmTrades.addAll(NseWdmZipParser.parseDailyTradesZip(Path.of("datasets/nse/dly04122026.zip"), wdmMaster).observations());

        var wdmReport = FinancialAccuracyAuditService.auditObservations(wdmTrades, master, 1);

        System.out.println("=== CORP BOND AUDIT ===");
        System.out.println("total=" + corpReport.totalTrades()
                + " matched=" + corpReport.matchedToMaster()
                + " unmatched=" + corpReport.unmatchedToMaster()
                + " ineligible=" + corpReport.ineligibleOrIncompleteTerms()
                + " priced=" + corpReport.pricedSuccessfully()
                + " failures=" + corpReport.solverFailures());
        System.out.println("exclusions=" + corpReport.exclusionReasons());
        System.out.println("priceErr=" + corpReport.cleanPriceErrors());
        System.out.println("yieldBpsErr=" + corpReport.yieldBpsErrors());
        corpReport.sampleRows().stream()
                .sorted(Comparator.comparingDouble(FinancialAccuracyAuditService.TradeAuditRow::cleanPriceAbsError).reversed())
                .limit(5)
                .forEach(r -> System.out.println("  TOP_CORP_ERR: " + r));

        System.out.println("=== WDM GOVT/DEBT AUDIT ===");
        System.out.println("total=" + wdmReport.totalTrades()
                + " matched=" + wdmReport.matchedToMaster()
                + " unmatched=" + wdmReport.unmatchedToMaster()
                + " ineligible=" + wdmReport.ineligibleOrIncompleteTerms()
                + " priced=" + wdmReport.pricedSuccessfully()
                + " failures=" + wdmReport.solverFailures());
        System.out.println("exclusions=" + wdmReport.exclusionReasons());
        System.out.println("priceErr=" + wdmReport.cleanPriceErrors());
        System.out.println("yieldBpsErr=" + wdmReport.yieldBpsErrors());
        wdmReport.sampleRows().stream()
                .sorted(Comparator.comparingDouble(FinancialAccuracyAuditService.TradeAuditRow::cleanPriceAbsError).reversed())
                .limit(5)
                .forEach(r -> System.out.println("  TOP_WDM_ERR: " + r));

        assertThat(corpReport.pricedSuccessfully()).isGreaterThan(300);
        assertThat(wdmReport.pricedSuccessfully()).isGreaterThan(30);
        assertThat(corpReport.solverFailures()).isZero();
        assertThat(wdmReport.solverFailures()).isZero();
    }

    @Test
    void priceYieldMonotonicityAndDurationConvexityHold() {
        BondTerms terms = BondTerms.fixed("IN0020020106", 0.0795, 2,
                LocalDate.of(2002, 8, 28), LocalDate.of(2032, 8, 28), DayCountConvention.ACT_365F);
        PricingContext ctx = PricingContext.build(terms,
                CashFlowGenerator.generate(Bond.of(terms), WeekendOnlyCalendar.INSTANCE),
                LocalDate.of(2026, 12, 7));

        double y0 = 0.0680;
        double dy = 0.0010; // +10 bps
        var pDown = PriceFromYield.price(ctx, y0 - dy, Compounding.PERIODIC, new CalculationTrace());
        var pBase = PriceFromYield.price(ctx, y0, Compounding.PERIODIC, new CalculationTrace());
        var pUp = PriceFromYield.price(ctx, y0 + dy, Compounding.PERIODIC, new CalculationTrace());

        // Strict monotonicity: higher yield => lower dirty & clean price
        assertThat(pDown.dirty()).isGreaterThan(pBase.dirty());
        assertThat(pBase.dirty()).isGreaterThan(pUp.dirty());

        // Taylor duration + convexity approximation matches central difference within 1e-3
        var risk = RiskCalculator.compute(ctx, y0, Compounding.PERIODIC, java.math.BigDecimal.valueOf(100), new CalculationTrace());
        double baseDirty = pBase.dirty().doubleValue();
        double dPApprox = -risk.modifiedDuration() * baseDirty * dy
                + 0.5 * risk.convexity() * baseDirty * dy * dy;
        double dPActual = pUp.dirty().doubleValue() - baseDirty;
        assertThat(Math.abs(dPApprox - dPActual)).isLessThan(1e-3);
        assertThat(risk.convexity()).isPositive();
    }
}
