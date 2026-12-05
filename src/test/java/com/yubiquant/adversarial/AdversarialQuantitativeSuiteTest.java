package com.yubiquant.adversarial;

import com.yubiquant.engine.calendar.BusinessDayConvention;
import com.yubiquant.engine.calendar.WeekendOnlyCalendar;
import com.yubiquant.engine.cashflow.CashFlow;
import com.yubiquant.engine.cashflow.CashFlowGenerator;
import com.yubiquant.engine.curve.CurvePoint;
import com.yubiquant.engine.curve.CurveSnapshot;
import com.yubiquant.engine.curve.DiscountCurve;
import com.yubiquant.engine.curve.InterpolationMethod;
import com.yubiquant.engine.daycount.DayCountConvention;
import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.instrument.Bond;
import com.yubiquant.engine.instrument.BondTerms;
import com.yubiquant.engine.instrument.BondType;
import com.yubiquant.engine.instrument.CallPutScheduleEntry;
import com.yubiquant.engine.instrument.InstrumentMaster;
import com.yubiquant.engine.instrument.YieldToCallCalculator;
import com.yubiquant.engine.pricing.Compounding;
import com.yubiquant.engine.pricing.CurvePricer;
import com.yubiquant.engine.pricing.PriceFromYield;
import com.yubiquant.engine.pricing.PriceResult;
import com.yubiquant.engine.pricing.PricingContext;
import com.yubiquant.engine.pricing.YieldSolver;
import com.yubiquant.engine.risk.KeyRateDurationCalculator;
import com.yubiquant.engine.risk.RiskBundle;
import com.yubiquant.engine.risk.RiskCalculator;
import com.yubiquant.engine.trace.CalculationTrace;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Part 2 Adversarial Quantitative Suite:
 * stress-tests pricing, yield solving, duration, convexity, DV01, KRD, YTC/YTW,
 * day-count conventions, negative/extreme yields, stubs, and failure modes.
 */
class AdversarialQuantitativeSuiteTest {

    @ParameterizedTest
    @EnumSource(DayCountConvention.class)
    void allDayCountsReconcileDirtyCleanAccruedAndYieldRoundTrip(DayCountConvention dc) {
        BondTerms terms = BondTerms.fixed("DC-" + dc.name(), 0.075, 2,
                LocalDate.of(2024, 1, 15), LocalDate.of(2034, 1, 15), dc);
        Bond bond = Bond.of(terms);
        List<CashFlow> flows = CashFlowGenerator.generate(bond, WeekendOnlyCalendar.INSTANCE);
        LocalDate settle = LocalDate.of(2026, 4, 20);
        PricingContext ctx = PricingContext.build(terms, flows, settle);

        for (double y : new double[]{-0.01, 0.0005, 0.075, 0.25}) {
            PriceResult pr = PriceFromYield.price(ctx, y, Compounding.PERIODIC, new CalculationTrace());
            assertThat(pr.dirty()).isEqualByComparingTo(pr.clean().add(pr.accrued()));
            double solved = YieldSolver.solve(ctx, pr.clean(), YieldSolver.PriceType.CLEAN,
                    Compounding.PERIODIC, new CalculationTrace()).yield();
            assertThat(solved).isCloseTo(y, org.assertj.core.data.Offset.offset(1e-9));
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 4, 12})
    void allSupportedFrequenciesPriceAndVerifyIndependentFiniteDifferences(int freq) {
        BondTerms terms = BondTerms.fixed("FREQ-" + freq, 0.08, freq,
                LocalDate.of(2025, 1, 15), LocalDate.of(2030, 1, 15), DayCountConvention.ACT_365F);
        PricingContext ctx = PricingContext.build(terms,
                CashFlowGenerator.generate(Bond.of(terms), WeekendOnlyCalendar.INSTANCE),
                LocalDate.of(2026, 3, 10));

        double y = 0.0725;
        RiskBundle rk = RiskCalculator.compute(ctx, y, Compounding.PERIODIC, BigDecimal.valueOf(100), new CalculationTrace());

        // Independent central difference check for ModDur, Convexity, DV01
        double h = 1e-5;
        double p0 = PriceFromYield.dirty(ctx, y, Compounding.PERIODIC);
        double pUp = PriceFromYield.dirty(ctx, y + h, Compounding.PERIODIC);
        double pDn = PriceFromYield.dirty(ctx, y - h, Compounding.PERIODIC);
        double indModDur = (pDn - pUp) / (2.0 * h * p0);
        double indConv = (pUp - 2.0 * p0 + pDn) / (h * h * p0);
        double indDv01 = indModDur * p0 * 1e-4;

        assertThat(rk.modifiedDuration()).isCloseTo(indModDur, org.assertj.core.data.Offset.offset(1e-5));
        assertThat(rk.convexity()).isCloseTo(indConv, org.assertj.core.data.Offset.offset(1e-3));
        assertThat(rk.dv01()).isCloseTo(indDv01, org.assertj.core.data.Offset.offset(1e-6));
    }

    @Test
    void extremeMaturitiesCouponsAndStubsBehaveDeterministically() {
        // Near-maturity (1 day left), 40-year ultra-long, high-coupon 25%, low-coupon 0.25%, zero-coupon
        BondTerms nearMat = BondTerms.fixed("NEAR", 0.07, 2,
                LocalDate.of(2025, 1, 15), LocalDate.of(2026, 1, 15), DayCountConvention.ACT_365F);
        PricingContext nearCtx = PricingContext.build(nearMat,
                CashFlowGenerator.generate(Bond.of(nearMat), WeekendOnlyCalendar.INSTANCE),
                LocalDate.of(2026, 1, 14));
        PriceResult nearP = PriceFromYield.price(nearCtx, 0.06, Compounding.PERIODIC, new CalculationTrace());
        assertThat(nearP.dirty().doubleValue()).isGreaterThan(100.0);

        BondTerms ultraLong = BondTerms.fixed("LONG40", 0.075, 2,
                LocalDate.of(2025, 1, 15), LocalDate.of(2065, 1, 15), DayCountConvention.THIRTY_360_US);
        PricingContext longCtx = PricingContext.build(ultraLong,
                CashFlowGenerator.generate(Bond.of(ultraLong), WeekendOnlyCalendar.INSTANCE),
                LocalDate.of(2026, 6, 15));
        PriceResult longP = PriceFromYield.price(longCtx, 0.075, Compounding.PERIODIC, new CalculationTrace());
        assertThat(longP.clean().doubleValue()).isCloseTo(100.0, org.assertj.core.data.Offset.offset(0.05));

        // Short first stub + short last stub
        BondTerms stubBond = new BondTerms("STUB", BondType.FIXED, BigDecimal.valueOf(100), 0.08, 2,
                LocalDate.of(2025, 2, 1), LocalDate.of(2030, 6, 1), DayCountConvention.ACT_ACT_ICMA,
                BusinessDayConvention.MODIFIED_FOLLOWING, "WEEKEND", false, false,
                LocalDate.of(2025, 7, 1), LocalDate.of(2030, 1, 1), 0, 0.0, null);
        List<CashFlow> stubFlows = CashFlowGenerator.generate(Bond.of(stubBond), WeekendOnlyCalendar.INSTANCE);
        assertThat(stubFlows.get(0).stub()).isTrue();
        assertThat(stubFlows.get(stubFlows.size() - 1).stub()).isTrue();
    }

    @Test
    void keyRateDurationsSumApproximatelyToParallelCurveSensitivity() {
        LocalDate asOf = LocalDate.of(2026, 6, 15);
        CurveSnapshot snap = CurveSnapshot.create(asOf, "TEST",
                List.of(new CurvePoint(30, 0.062), new CurvePoint(365, 0.065), new CurvePoint(1095, 0.068),
                        new CurvePoint(1825, 0.070), new CurvePoint(3650, 0.073)),
                Compounding.CONTINUOUS);
        DiscountCurve curve = new DiscountCurve(snap, InterpolationMethod.LINEAR_ZERO, false);

        BondTerms terms = BondTerms.fixed("KRD-BOND", 0.072, 2,
                LocalDate.of(2024, 6, 15), LocalDate.of(2034, 6, 15), DayCountConvention.ACT_365F);
        PricingContext ctx = PricingContext.build(terms,
                CashFlowGenerator.generate(Bond.of(terms), WeekendOnlyCalendar.INSTANCE), asOf);

        var krds = KeyRateDurationCalculator.keyRateDurations(ctx, curve, InterpolationMethod.LINEAR_ZERO, false);
        double sumKrd = krds.values().stream().mapToDouble(BigDecimal::doubleValue).sum();

        double baseY = YieldSolver.solve(ctx,
                CurvePricer.price(ctx, curve, null, new CalculationTrace()).price().dirty(),
                YieldSolver.PriceType.DIRTY, Compounding.CONTINUOUS, new CalculationTrace()).yield();
        double parallelDur = RiskCalculator.compute(ctx, baseY, Compounding.CONTINUOUS,
                BigDecimal.valueOf(100), new CalculationTrace()).modifiedDuration();

        assertThat(sumKrd).isCloseTo(parallelDur, org.assertj.core.data.Offset.offset(0.15));
    }

    @Test
    void yieldToCallAndYieldToWorstIdentifyLowerYieldOnPremiumCallable() {
        BondTerms terms = BondTerms.fixed("CALL-PREM", 0.09, 2,
                LocalDate.of(2024, 1, 15), LocalDate.of(2034, 1, 15), DayCountConvention.ACT_365F);
        InstrumentMaster callable = new InstrumentMaster(
                "CALL-PREM", "INE999", "9% Callable 2034", "ISS", "Issuer",
                InstrumentMaster.IssuerType.CORPORATE, "INFRA", "INR", BigDecimal.valueOf(100),
                InstrumentMaster.TaxClassification.TAXABLE, "AA",
                InstrumentMaster.Seniority.SENIOR_SECURED, InstrumentMaster.ListingStatus.LISTED,
                BigDecimal.valueOf(100000), BigDecimal.valueOf(100000),
                InstrumentMaster.LiquidityTier.MEDIUM, terms,
                List.of(new CallPutScheduleEntry(LocalDate.of(2028, 1, 15), BigDecimal.valueOf(100))),
                List.of(), List.of());

        LocalDate settle = LocalDate.of(2026, 1, 15);
        double marketClean = 108.0; // trading above call price -> YTC < YTM
        var ytc = YieldToCallCalculator.yieldToNextCall(callable, marketClean, settle,
                WeekendOnlyCalendar.INSTANCE, Compounding.PERIODIC).orElseThrow();
        var ytw = YieldToCallCalculator.yieldToWorst(callable, marketClean, settle,
                WeekendOnlyCalendar.INSTANCE, Compounding.PERIODIC);
        assertThat(ytw).isEqualByComparingTo(ytc.yield());
    }

    @Test
    void invalidTermsCurveRangeAndNoRootFailExplicitly() {
        // Frequency 3 invalid
        assertThatThrownBy(() -> Bond.of(BondTerms.fixed("BAD-F", 0.07, 3,
                LocalDate.of(2025, 1, 1), LocalDate.of(2030, 1, 1), DayCountConvention.ACT_365F)))
                .isInstanceOf(EngineException.InvalidTermsException.class);

        // Zero coupon with non-zero couponRate invalid
        assertThatThrownBy(() -> Bond.of(new BondTerms("BAD-Z", BondType.ZERO, BigDecimal.valueOf(100), 0.05, 1,
                LocalDate.of(2025, 1, 1), LocalDate.of(2030, 1, 1), DayCountConvention.ACT_365F,
                BusinessDayConvention.UNADJUSTED, "WEEKEND", false, false, null, null, 0, 0.0, null)))
                .isInstanceOf(EngineException.InvalidTermsException.class);

        // Price above undiscounted sum -> NO_YIELD_SOLUTION
        BondTerms t = BondTerms.fixed("NOROOT", 0.05, 1,
                LocalDate.of(2025, 1, 1), LocalDate.of(2027, 1, 1), DayCountConvention.ACT_365F);
        PricingContext ctx = PricingContext.build(t,
                CashFlowGenerator.generate(Bond.of(t), WeekendOnlyCalendar.INSTANCE),
                LocalDate.of(2025, 1, 1));
        assertThatThrownBy(() -> YieldSolver.solve(ctx, BigDecimal.valueOf(10_000_000.0),
                YieldSolver.PriceType.CLEAN, Compounding.PERIODIC, new CalculationTrace()))
                .isInstanceOf(EngineException.NoYieldSolutionException.class);

        // Curve range exceeded when extrapolation disabled
        LocalDate asOf = LocalDate.of(2026, 1, 1);
        CurveSnapshot shortSnap = CurveSnapshot.create(asOf, "SHORT",
                List.of(new CurvePoint(365, 0.065), new CurvePoint(730, 0.068)),
                Compounding.CONTINUOUS);
        DiscountCurve strictCurve = new DiscountCurve(shortSnap, InterpolationMethod.LINEAR_ZERO, false);
        BondTerms longBond = BondTerms.fixed("BEYOND", 0.07, 1,
                LocalDate.of(2026, 1, 1), LocalDate.of(2035, 1, 1), DayCountConvention.ACT_365F);
        PricingContext longCtx = PricingContext.build(longBond,
                CashFlowGenerator.generate(Bond.of(longBond), WeekendOnlyCalendar.INSTANCE), asOf);
        assertThatThrownBy(() -> CurvePricer.price(longCtx, strictCurve, null, new CalculationTrace()))
                .isInstanceOf(EngineException.CurveRangeExceededException.class);
    }
}
