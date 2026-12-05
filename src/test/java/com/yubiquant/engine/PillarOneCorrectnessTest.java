package com.yubiquant.engine;

import com.yubiquant.engine.calendar.BusinessDayConvention;
import com.yubiquant.engine.calendar.WeekendOnlyCalendar;
import com.yubiquant.engine.cashflow.CashFlow;
import com.yubiquant.engine.cashflow.CashFlowGenerator;
import com.yubiquant.engine.cashflow.CashFlowType;
import com.yubiquant.engine.cashflow.StubRule;
import com.yubiquant.engine.daycount.DayCountConvention;
import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.instrument.Bond;
import com.yubiquant.engine.instrument.BondTerms;
import com.yubiquant.engine.instrument.BondType;
import com.yubiquant.engine.pricing.Compounding;
import com.yubiquant.engine.pricing.PriceFromYield;
import com.yubiquant.engine.pricing.PricingContext;
import com.yubiquant.engine.pricing.YieldSolver;
import com.yubiquant.engine.trace.CalculationTrace;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PillarOneCorrectnessTest {

    @Test
    void irregularStubsZeroCouponFloatingAndLargeNotionalPriceAndRoundTripAccurately() {
        LocalDate settle = LocalDate.of(2026, 12, 7);
        List<BondTerms> cases = List.of(
                // Short first stub
                new BondTerms("SHORT-FIRST", BondType.FIXED, BigDecimal.valueOf(100), 0.08, 2,
                        LocalDate.of(2026, 9, 15), LocalDate.of(2031, 6, 15), DayCountConvention.ACT_365F,
                        BusinessDayConvention.UNADJUSTED, WeekendOnlyCalendar.ID, false, false,
                        LocalDate.of(2026, 12, 15), null, 0, 0.0, null),
                // Long first stub
                new BondTerms("LONG-FIRST", BondType.FIXED, BigDecimal.valueOf(100), 0.075, 2,
                        LocalDate.of(2026, 3, 1), LocalDate.of(2031, 6, 15), DayCountConvention.ACT_ACT_ICMA,
                        BusinessDayConvention.MODIFIED_FOLLOWING, WeekendOnlyCalendar.ID, false, false,
                        LocalDate.of(2026, 12, 15), null, 0, 0.0, null),
                // Short final stub
                new BondTerms("SHORT-LAST", BondType.FIXED, BigDecimal.valueOf(100), 0.0725, 2,
                        LocalDate.of(2025, 6, 15), LocalDate.of(2030, 9, 1), DayCountConvention.THIRTY_E_360,
                        BusinessDayConvention.UNADJUSTED, WeekendOnlyCalendar.ID, false, false,
                        null, LocalDate.of(2030, 6, 15), 0, 0.0, null),
                // Long final stub
                new BondTerms("LONG-LAST", BondType.FIXED, BigDecimal.valueOf(100), 0.085, 2,
                        LocalDate.of(2025, 6, 15), LocalDate.of(2031, 3, 1), DayCountConvention.THIRTY_360_US,
                        BusinessDayConvention.UNADJUSTED, WeekendOnlyCalendar.ID, false, false,
                        null, LocalDate.of(2030, 6, 15), 0, 0.0, null),
                // Zero-coupon bond
                new BondTerms("ZERO-CPN", BondType.ZERO, BigDecimal.valueOf(100), 0.0, 2,
                        LocalDate.of(2025, 1, 15), LocalDate.of(2030, 1, 15), DayCountConvention.ACT_365F,
                        BusinessDayConvention.UNADJUSTED, WeekendOnlyCalendar.ID, false, false,
                        null, null, 0, 0.0, null),
                // Floating-rate bond
                new BondTerms("FRN-1", BondType.FLOATING, BigDecimal.valueOf(100), 0.065, 4,
                        LocalDate.of(2025, 1, 15), LocalDate.of(2029, 1, 15), DayCountConvention.ACT_360,
                        BusinessDayConvention.FOLLOWING, WeekendOnlyCalendar.ID, false, false,
                        null, null, 0, 0.0125, 0.0675),
                // High coupon & large notional (1e9)
                new BondTerms("HIGH-CPN-LARGE", BondType.FIXED, new BigDecimal("1000000000"), 0.25, 1,
                        LocalDate.of(2024, 1, 1), LocalDate.of(2032, 1, 1), DayCountConvention.ACT_ACT_ISDA,
                        BusinessDayConvention.UNADJUSTED, WeekendOnlyCalendar.ID, true, false,
                        null, null, 0, 0.0, null),
                // Near-maturity (3 days to maturity)
                BondTerms.fixed("NEAR-MAT", 0.07, 2, LocalDate.of(2021, 12, 10), LocalDate.of(2026, 12, 10), DayCountConvention.ACT_365F)
        );

        double[] yields = {-0.015, 0.00001, 0.068, 0.45};
        double maxRoundTripPriceErr = 0.0;
        double sumRoundTripPriceErr = 0.0;
        int totalRoundTrips = 0;

        for (BondTerms terms : cases) {
            List<CashFlow> flows = CashFlowGenerator.generate(Bond.of(terms), WeekendOnlyCalendar.INSTANCE);
            assertThat(flows.stream().anyMatch(cf -> cf.type() == CashFlowType.PRINCIPAL || cf.type() == CashFlowType.COUPON_AND_PRINCIPAL)).isTrue();
            PricingContext ctx = PricingContext.build(terms, flows, settle);

            for (double y : yields) {
                var p1 = PriceFromYield.price(ctx, y, Compounding.PERIODIC, new CalculationTrace());
                var solved = YieldSolver.solve(ctx, p1.clean(), YieldSolver.PriceType.CLEAN, Compounding.PERIODIC, new CalculationTrace());
                var p2 = PriceFromYield.price(ctx, solved.yield(), Compounding.PERIODIC, new CalculationTrace());

                double err = Math.abs(p2.clean().doubleValue() - p1.clean().doubleValue());
                maxRoundTripPriceErr = Math.max(maxRoundTripPriceErr, err);
                sumRoundTripPriceErr += err;
                totalRoundTrips++;
                assertThat(err).isLessThan(1e-5 * terms.faceValue().doubleValue() / 100.0);
            }
        }
        System.out.println("PILLAR1_ROUND_TRIP: cases=" + totalRoundTrips
                + " meanErr=" + (sumRoundTripPriceErr / totalRoundTrips)
                + " maxErr=" + maxRoundTripPriceErr);
    }

    @Test
    void unsupportedOrInvalidTermSheetsThrowExplicitValidationErrors() {
        // Matured on settlement
        BondTerms matured = BondTerms.fixed("MAT", 0.07, 2,
                LocalDate.of(2020, 1, 1), LocalDate.of(2025, 1, 1), DayCountConvention.ACT_365F);
        assertThatThrownBy(() -> PricingContext.build(matured,
                CashFlowGenerator.generate(Bond.of(matured), WeekendOnlyCalendar.INSTANCE),
                LocalDate.of(2026, 12, 7)))
                .isInstanceOf(EngineException.class);

        // Zero-coupon with non-zero coupon
        BondTerms badZero = new BondTerms("BAD-Z", BondType.ZERO, BigDecimal.valueOf(100), 0.05, 2,
                LocalDate.of(2025, 1, 1), LocalDate.of(2030, 1, 1), DayCountConvention.ACT_365F,
                BusinessDayConvention.UNADJUSTED, WeekendOnlyCalendar.ID, false, false,
                null, null, 0, 0.0, null);
        assertThatThrownBy(badZero::validate).isInstanceOf(EngineException.InvalidTermsException.class);

        // Negative face value
        BondTerms badFace = new BondTerms("BAD-F", BondType.FIXED, BigDecimal.valueOf(-100), 0.05, 2,
                LocalDate.of(2025, 1, 1), LocalDate.of(2030, 1, 1), DayCountConvention.ACT_365F,
                BusinessDayConvention.UNADJUSTED, WeekendOnlyCalendar.ID, false, false,
                null, null, 0, 0.0, null);
        assertThatThrownBy(badFace::validate).isInstanceOf(EngineException.InvalidTermsException.class);

        // Unsupported frequency
        BondTerms badFreq = BondTerms.fixed("BAD-Q", 0.05, 3,
                LocalDate.of(2025, 1, 1), LocalDate.of(2030, 1, 1), DayCountConvention.ACT_365F);
        assertThatThrownBy(badFreq::validate).isInstanceOf(EngineException.InvalidTermsException.class);
    }
}
