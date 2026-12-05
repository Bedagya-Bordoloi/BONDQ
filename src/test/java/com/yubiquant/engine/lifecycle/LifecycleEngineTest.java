package com.yubiquant.engine.lifecycle;

import com.yubiquant.engine.calendar.WeekendOnlyCalendar;
import com.yubiquant.engine.daycount.DayCountConvention;
import com.yubiquant.engine.instrument.BondTerms;
import com.yubiquant.engine.instrument.CallPutScheduleEntry;
import com.yubiquant.engine.instrument.InstrumentMaster;
import com.yubiquant.engine.instrument.YieldToCallCalculator;
import com.yubiquant.engine.pricing.Compounding;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class LifecycleEngineTest {

    private static InstrumentMaster sampleGsec() {
        BondTerms terms = BondTerms.fixed(
                "IN0020250010", 0.0710, 2,
                LocalDate.of(2025, 4, 15),
                LocalDate.of(2035, 4, 15),
                DayCountConvention.THIRTY_360_US);
        return new InstrumentMaster(
                "IN0020250010", "IN0020250010", "7.10% GOI 2035",
                "GOI", "Government of India", InstrumentMaster.IssuerType.SOVEREIGN,
                "SOVEREIGN", "INR", BigDecimal.valueOf(100),
                InstrumentMaster.TaxClassification.GSEC_EXEMPT_TDS, "SOV",
                InstrumentMaster.Seniority.SENIOR_SECURED, InstrumentMaster.ListingStatus.LISTED,
                BigDecimal.valueOf(10000), BigDecimal.valueOf(10000),
                InstrumentMaster.LiquidityTier.HIGH, terms,
                List.of(), List.of(), List.of());
    }

    @Test
    void xirrConvergesForRegularAndIrregularCashflows() {
        // Simple 1-year 10% bond: -1000 at t=0, +1100 at t=1y
        var flows = List.of(
                new DatedCashFlow(LocalDate.of(2025, 1, 1), new BigDecimal("-1000")),
                new DatedCashFlow(LocalDate.of(2026, 1, 1), new BigDecimal("1100"))
        );
        XirrSolver.XirrResult res = XirrSolver.solve(flows);
        assertThat(res.status()).isEqualTo(XirrSolver.Status.CONVERGED);
        assertThat(res.rate().doubleValue()).isCloseTo(0.10, org.assertj.core.data.Offset.offset(1e-6));

        // Irregular negative + positive pattern
        var irregular = List.of(
                new DatedCashFlow(LocalDate.of(2025, 1, 1), new BigDecimal("-500")),
                new DatedCashFlow(LocalDate.of(2025, 7, 1), new BigDecimal("-500")),
                new DatedCashFlow(LocalDate.of(2026, 1, 1), new BigDecimal("1080"))
        );
        XirrSolver.XirrResult irrRes = XirrSolver.solve(irregular);
        assertThat(irrRes.status()).isEqualTo(XirrSolver.Status.CONVERGED);
        assertThat(irrRes.rate().doubleValue()).isGreaterThan(0.05);
    }

    @Test
    void xirrHandlesSameSignAndInsufficientFlows() {
        var sameSign = List.of(
                new DatedCashFlow(LocalDate.of(2025, 1, 1), new BigDecimal("100")),
                new DatedCashFlow(LocalDate.of(2026, 1, 1), new BigDecimal("200"))
        );
        assertThat(XirrSolver.solve(sameSign).status()).isEqualTo(XirrSolver.Status.SAME_SIGN_CASHFLOWS);
        assertThat(XirrSolver.solve(List.of(sameSign.get(0))).status()).isEqualTo(XirrSolver.Status.INSUFFICIENT_CASHFLOWS);
    }

    @Test
    void lifecycleHoldToMaturityReconcilesConservationInvariants() {
        InstrumentMaster gsec = sampleGsec();
        LifecycleRequest req = new LifecycleRequest(
                gsec,
                LocalDate.of(2025, 4, 15),
                new BigDecimal("100000"),
                0.0710,
                null,
                LocalDate.of(2035, 4, 15),
                LifecycleRequest.ExitMode.HOLD_TO_MATURITY,
                null, null, null, null,
                Compounding.PERIODIC,
                TransactionCosts.standardIndianInstitutional(),
                TransactionCosts.zero(),
                ReinvestmentAssumption.atRate(0.065),
                TaxProfile.defaultIndianResident30Pct()
        );

        LifecycleResult res = LifecycleSimulator.simulate(req, WeekendOnlyCalendar.INSTANCE);

        // Dirty == Clean + Accrued
        assertThat(res.entry().dirtyPricePer100())
                .isEqualByComparingTo(res.entry().cleanPricePer100().add(res.entry().accruedInterestPer100()));
        // 20 semi-annual coupons of 3,550 each = 71,000
        assertThat(res.returns().couponIncome()).isEqualByComparingTo(new BigDecimal("71000.0000"));
        assertThat(res.returns().reinvestmentIncome().signum()).isPositive();
        assertThat(res.tax().tdsDeducted()).isEqualByComparingTo(BigDecimal.ZERO); // GSEC_EXEMPT_TDS
        assertThat(res.xirr().status()).isEqualTo(XirrSolver.Status.CONVERGED);
        // Gross - txCosts - tax == netProfit
        BigDecimal expectedNet = res.returns().grossProfit()
                .subtract(res.returns().totalTransactionCosts())
                .subtract(res.returns().totalTax());
        assertThat(res.returns().netProfit()).isEqualByComparingTo(expectedNet);
    }

    @Test
    void lifecycleEarlySaleUsesPricingEngineAndLtcgRules() {
        InstrumentMaster gsec = sampleGsec();
        LifecycleRequest req = new LifecycleRequest(
                gsec,
                LocalDate.of(2025, 4, 15),
                new BigDecimal("100000"),
                0.0710,
                null,
                LocalDate.of(2027, 4, 15),
                LifecycleRequest.ExitMode.EARLY_SALE_BY_YIELD,
                0.0610, // yields fell 100 bps -> capital gain
                null, null, null,
                Compounding.PERIODIC,
                TransactionCosts.zero(),
                TransactionCosts.zero(),
                ReinvestmentAssumption.none(),
                TaxProfile.defaultIndianResident30Pct()
        );

        LifecycleResult res = LifecycleSimulator.simulate(req, WeekendOnlyCalendar.INSTANCE);
        assertThat(res.returns().capitalGainLoss().signum()).isPositive();
        assertThat(res.tax().holdingClassification()).isEqualTo("LONG_TERM");
        assertThat(res.xirr().status()).isEqualTo(XirrSolver.Status.CONVERGED);
        assertThat(res.xirr().rate().doubleValue()).isGreaterThan(0.06);
    }

    @Test
    void yieldToCallComputesForCallableInstrument() {
        BondTerms terms = BondTerms.fixed(
                "CORP-CALL-2030", 0.085, 2,
                LocalDate.of(2025, 1, 15),
                LocalDate.of(2030, 1, 15),
                DayCountConvention.ACT_365F);
        InstrumentMaster callable = new InstrumentMaster(
                "CORP-CALL-2030", "INE001A08011", "8.50% Corp Callable 2030",
                "CORP1", "Alpha Corp", InstrumentMaster.IssuerType.CORPORATE,
                "INFRA", "INR", BigDecimal.valueOf(100),
                InstrumentMaster.TaxClassification.TAXABLE, "AA+",
                InstrumentMaster.Seniority.SENIOR_SECURED, InstrumentMaster.ListingStatus.LISTED,
                BigDecimal.valueOf(100000), BigDecimal.valueOf(100000),
                InstrumentMaster.LiquidityTier.MEDIUM, terms,
                List.of(new CallPutScheduleEntry(LocalDate.of(2028, 1, 15), BigDecimal.valueOf(101))),
                List.of(), List.of());

        var ytc = YieldToCallCalculator.yieldToNextCall(
                callable, 102.50, LocalDate.of(2025, 7, 15), WeekendOnlyCalendar.INSTANCE, Compounding.PERIODIC);
        assertThat(ytc).isPresent();
        assertThat(ytc.get().yield().doubleValue()).isBetween(0.05, 0.10);
    }
}
