package com.yubiquant.engine.curve;

import com.yubiquant.TestSupport;
import com.yubiquant.engine.calendar.FileBackedCalendar;
import com.yubiquant.engine.cashflow.CashFlowGenerator;
import com.yubiquant.engine.daycount.DayCountConvention;
import com.yubiquant.engine.demand.ClearingPriceSolver;
import com.yubiquant.engine.demand.DemandRow;
import com.yubiquant.engine.demand.ElasticityEstimator;
import com.yubiquant.engine.demand.ElasticityFit;
import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.error.ErrorCode;
import com.yubiquant.engine.instrument.Bond;
import com.yubiquant.engine.instrument.BondTerms;
import com.yubiquant.engine.instrument.BondType;
import com.yubiquant.engine.pricing.Compounding;
import com.yubiquant.engine.pricing.CurvePricer;
import com.yubiquant.engine.pricing.ParCoupon;
import com.yubiquant.engine.pricing.PriceFromYield;
import com.yubiquant.engine.pricing.PricingContext;
import com.yubiquant.engine.trace.CalculationTrace;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

class CurveAndDemandTest {
    private static final LocalDate AS_OF = LocalDate.of(2026, 12, 1);
    private static final List<CurvePoint> PTS = List.of(new CurvePoint(30, 0.06), new CurvePoint(365, 0.065),
            new CurvePoint(1825, 0.07), new CurvePoint(10950, 0.072));

    private static CurveSnapshot snap() {
        return CurveSnapshot.create(AS_OF, "t", PTS, Compounding.CONTINUOUS);
    }

    @Test
    void contentAddressedAndChecksummed() {
        assertThat(snap().versionId()).isEqualTo(snap().versionId()).startsWith("cv-");
        assertThat(snap().checksum()).hasSize(64);
        assertThat(CurveSnapshot.create(AS_OF, "t2", PTS, null).versionId()).isNotEqualTo(snap().versionId());
        assertThat(snap().status()).isEqualTo(CurveStatus.ACTIVE);
    }

    @Test
    void interpolatorsAgreeAtPillarsAndDifferBetween() {
        DiscountCurve lin = new DiscountCurve(snap(), InterpolationMethod.LINEAR_ZERO, false);
        DiscountCurve log = new DiscountCurve(snap(), InterpolationMethod.LOG_LINEAR_DISCOUNT, false);
        LocalDate pillar = AS_OF.plusDays(365);
        assertThat(lin.discountFactor(pillar)).isCloseTo(Math.exp(-0.065), within(1e-15));
        assertThat(log.discountFactor(pillar)).isCloseTo(Math.exp(-0.065), within(1e-15));
        LocalDate mid = AS_OF.plusDays(1095);
        double t = 1095 / 365.0;
        double w = (t - 1.0) / (5.0 - 1.0);
        assertThat(lin.discountFactor(mid)).isCloseTo(Math.exp(-(0.065 + w * 0.005) * t), within(1e-15));
        assertThat(log.discountFactor(mid)).isCloseTo(Math.exp(-(0.065 + w * (0.35 - 0.065))), within(1e-15));
        assertThat(lin.discountFactor(AS_OF)).isEqualTo(1.0);
    }

    @Test
    void rangeExceededUnlessFlatExtrapolation() {
        LocalDate far = AS_OF.plusYears(40);
        assertThatThrownBy(() -> new DiscountCurve(snap(), null, false).discountFactor(far))
                .isInstanceOf(EngineException.CurveRangeExceededException.class);
        DiscountCurve flat = new DiscountCurve(snap(), null, true);
        assertThat(flat.extrapolated(far)).isTrue();
        assertThat(flat.discountFactor(far)).isCloseTo(Math.exp(-0.072 * flat.time(far)), within(1e-15));
        assertThatThrownBy(() -> flat.discountFactor(AS_OF.minusDays(1))).isInstanceOf(EngineException.class);
    }

    @Test
    void forwardRateIsConsistentWithDiscountFactors() {
        DiscountCurve c = new DiscountCurve(snap(), null, false);
        LocalDate s = AS_OF.plusDays(400);
        LocalDate e = AS_OF.plusDays(582);
        double f = ForwardRateCalculator.forward(c, s, e, 0.5);
        assertThat(c.discountFactor(s) / c.discountFactor(e)).isCloseTo(1 + 0.5 * f, within(1e-14));
    }

    @Test
    void curvePriceAndZSpreadRoundTrip() {
        BondTerms t = BondTerms.fixed("C", 0.07, 2, AS_OF, AS_OF.plusYears(10), DayCountConvention.THIRTY_360_US);
        PricingContext ctx = PricingContext.build(t, CashFlowGenerator.generate(Bond.of(t), TestSupport.CALENDARS.get("WEEKEND")), AS_OF);
        DiscountCurve curve = new DiscountCurve(snap(), null, false);
        CalculationTrace trace = new CalculationTrace();
        CurvePricer.CurvePriceResult flat = CurvePricer.price(ctx, curve, null, trace);
        assertThat(flat.zSpread()).isNull();
        CurvePricer.CurvePriceResult z = CurvePricer.price(ctx, curve, flat.price().dirty(), trace);
        assertThat(z.zSpread()).isCloseTo(0.0, within(1e-9));
        CurvePricer.CurvePriceResult z2 = CurvePricer.price(ctx, curve, flat.price().dirty().subtract(BigDecimal.ONE), trace);
        assertThat(z2.zSpread()).isPositive();
        assertThat(trace.steps()).isNotEmpty();
        assertThatThrownBy(() -> CurvePricer.checkCompounding(Compounding.PERIODIC, curve))
                .extracting(ex -> ((EngineException) ex).code()).isEqualTo(ErrorCode.INVALID_TERMS);
    }

    @Test
    void floaterProjectsForwardsAfterTheFixedPeriod() {
        BondTerms frn = new BondTerms("F", BondType.FLOATING, null, 0.0, 4, AS_OF.minusMonths(1), AS_OF.plusYears(3),
                DayCountConvention.ACT_360, null, null, false, false, null, null, 0, 0.01, 0.05);
        DiscountCurve curve = new DiscountCurve(snap(), null, false);
        var flows = CashFlowGenerator.generate(Bond.of(frn), TestSupport.CALENDARS.get("WEEKEND"),
                ForwardRateCalculator.projector(curve, 0.05));
        // periods starting on or before the curve date are fixed at lastResetRate + spread
        assertThat(flows.get(0).rate()).isCloseTo(0.06, within(1e-15));
        assertThat(flows.get(1).rate()).isCloseTo(0.06, within(1e-15));
        // later periods use curve forwards (~6.5-7%) + 1% spread
        assertThat(flows.get(2).rate()).isGreaterThan(0.07);
    }

    @Test
    void demandFitClearingAndProceeds() {
        List<DemandRow> rows = new ArrayList<>();
        double[] noise = {0.01, -0.01, 0.005, -0.005, 0.0, 0.008, -0.008, 0.002};
        for (int i = 0; i < noise.length; i++) {
            double p = 85 + 5 * i;
            rows.add(new DemandRow(p, 4000 * Math.pow(p / 100, -2.0) * Math.exp(noise[i])));
        }
        ElasticityFit fit = ElasticityEstimator.fit(rows, 0.6);
        assertThat(fit.elasticity()).isCloseTo(2.0, within(0.1));
        assertThat(fit.rSquared()).isGreaterThan(0.99);
        assertThat(fit.arcElasticity()).isPositive();
        ClearingPriceSolver.ClearingResult cr = ClearingPriceSolver.solve(fit, 3000, 1500.0);
        assertThat(fit.quantityAt(cr.clearingPrice())).isCloseTo(3000, within(3000 * 1e-9));
        // e > 1: proceeds fall as price rises past P*, so the proceeds maximiser is P* itself
        assertThat(cr.proceedsMaxPrice()).isCloseTo(cr.clearingPrice(), within(1e-6));
        ElasticityFit inelastic = new ElasticityFit(0.5, fit.intercept(), 0.9, 0.01, 8, 0.5);
        ClearingPriceSolver.ClearingResult cr2 = ClearingPriceSolver.solve(inelastic, 3000, 1500.0);
        assertThat(inelastic.quantityAt(cr2.proceedsMaxPrice())).isCloseTo(1500, within(1e-3));
        assertThatThrownBy(() -> ClearingPriceSolver.solve(fit, 3000, 4000.0)).isInstanceOf(EngineException.class);
    }

    @Test
    void parCouponPricesTemplateAtPar() {
        BondTerms t = BondTerms.fixed("T", 0.05, 2, AS_OF, AS_OF.plusYears(5), DayCountConvention.ACT_ACT_ICMA);
        double c = ParCoupon.solve(t, TestSupport.CALENDARS.get("WEEKEND"), AS_OF, 0.0731, Compounding.PERIODIC);
        assertThat(c).isCloseTo(0.0731, within(1e-12));
        BondTerms par = t.withCoupon(c);
        PricingContext ctx = PricingContext.build(par, CashFlowGenerator.generate(Bond.of(par), TestSupport.CALENDARS.get("WEEKEND")), AS_OF);
        assertThat(PriceFromYield.dirty(ctx, 0.0731, Compounding.PERIODIC)).isCloseTo(100.0, within(1e-9));
    }

    @Test
    void holidayFileParsingIsStrict() {
        FileBackedCalendar cal = FileBackedCalendar.parse("X", List.of("# comment", "2026-01-26 # holiday", ""));
        assertThat(cal.size()).isEqualTo(1);
        assertThat(cal.isBusinessDay(LocalDate.of(2026, 1, 26))).isFalse();
        assertThatThrownBy(() -> FileBackedCalendar.parse("X", List.of("2026-13-01")))
                .isInstanceOf(EngineException.InvalidTermsException.class);
    }
}
