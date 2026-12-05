package com.yubiquant.engine.pricing;

import com.yubiquant.TestSupport;
import com.yubiquant.engine.daycount.DayCountConvention;
import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.error.ErrorCode;
import com.yubiquant.engine.instrument.BondTerms;
import com.yubiquant.engine.instrument.BondType;
import com.yubiquant.engine.validation.ValuationCase;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.math.BigDecimal;
import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.assertj.core.api.Assertions.within;

class SolverEdgeCaseTest {
    private static final LocalDate ISSUE = LocalDate.of(2024, 1, 15);

    private static PricingContext ctx(double coupon, int years, LocalDate settle) {
        BondTerms t = BondTerms.fixed("S", coupon, 2, ISSUE, ISSUE.plusYears(years), DayCountConvention.ACT_ACT_ICMA);
        return TestSupport.checks().context(new ValuationCase(t, settle, 0.05));
    }

    private static double solve(PricingContext c, double dirty) {
        return YieldSolver.solve(c, new BigDecimal(dirty), YieldSolver.PriceType.DIRTY, Compounding.PERIODIC, null).yield();
    }

    @ParameterizedTest(name = "coupon {0}, {1}y, yield {2}")
    @CsvSource({
            "0.0, 30, 0.15",      // deep discount zero-coupon-like
            "0.00125, 10, 0.04",  // near-zero coupon
            "0.05, 5, -0.01",     // negative yield
            "0.12, 30, 0.001",    // deep premium
            "0.05, 1, 0.05"})
    void roundTripsToWithin1e9(double coupon, int years, double y) {
        PricingContext c = ctx(coupon, years, ISSUE.plusDays(40));
        assertThat(solve(c, PriceFromYield.dirty(c, y, Compounding.PERIODIC))).isCloseTo(y, within(1e-9));
    }

    @Test
    void zeroCouponMatchesClosedForm() {
        BondTerms z = new BondTerms("Z", BondType.ZERO, null, 0.0, 2, ISSUE, ISSUE.plusYears(10), DayCountConvention.ACT_ACT_ICMA,
                null, null, false, false, null, null, 0, 0.0, null);
        PricingContext c = TestSupport.checks().context(new ValuationCase(z, ISSUE, 0.06));
        // settle on issue: t = 10 years exactly under ICMA notional annual periods
        assertThat(c.time(0)).isEqualTo(10.0);
        assertThat(PriceFromYield.dirty(c, 0.06, Compounding.PERIODIC)).isCloseTo(100 / Math.pow(1.03, 20), within(1e-12));
    }

    @Test
    void parBondOnCouponDatePricesAt100() {
        PricingContext c = ctx(0.065, 7, ISSUE.plusMonths(18));
        PriceResult p = PriceFromYield.price(c, 0.065, Compounding.PERIODIC, null);
        assertThat(p.clean()).isEqualByComparingTo("100.00000000");
        assertThat(p.accrued()).isEqualByComparingTo("0E-8");
    }

    @Test
    void priceAboveAttainableMaximumHasNoSolution() {
        PricingContext c = ctx(0.05, 5, ISSUE.plusDays(10));
        double pMin = PriceFromYield.dirty(c, Compounding.PERIODIC.minYield(2), Compounding.PERIODIC);
        assertThatThrownBy(() -> solve(c, pMin * 1.5))
                .isInstanceOf(EngineException.NoYieldSolutionException.class);
    }

    @Test
    void nonPositivePriceHasNoSolution() {
        PricingContext c = ctx(0.05, 5, ISSUE.plusDays(10));
        for (String bad : new String[]{"0", "-5"}) {
            assertThatThrownBy(() -> YieldSolver.solve(c, new BigDecimal(bad), YieldSolver.PriceType.CLEAN, Compounding.PERIODIC, null))
                    .isInstanceOf(EngineException.class)
                    .extracting(e -> ((EngineException) e).code()).isEqualTo(ErrorCode.NO_YIELD_SOLUTION);
        }
    }

    @Test
    void solverFallsBackToBisectionWhenDerivativeVanishes() {
        // f(x) = x^3 has f'(0) = 0; starting at 0 forces a bisection step
        BracketedNewtonSolver.Result r = BracketedNewtonSolver.solve(x -> x * x * x - 0.125, x -> 3 * x * x, -1, 2, 0.0, 1e-14, 200);
        assertThat(r.root()).isCloseTo(0.5, within(1e-6));
    }

    @Test
    void compoundingsAreDistinctAndConsistent() {
        PricingContext c = ctx(0.05, 5, ISSUE.plusDays(10));
        double periodic = PriceFromYield.dirty(c, 0.05, Compounding.PERIODIC);
        double annual = PriceFromYield.dirty(c, 0.05, Compounding.ANNUAL);
        double cont = PriceFromYield.dirty(c, 0.05, Compounding.CONTINUOUS);
        assertThat(cont).isLessThan(periodic);
        assertThat(periodic).isLessThan(annual);
        double y = YieldSolver.solve(c, new BigDecimal(cont), YieldSolver.PriceType.DIRTY, Compounding.CONTINUOUS, null).yield();
        assertThat(y).isCloseTo(0.05, within(1e-9));
    }

    @Test
    void cleanInputAddsAccrued() {
        PricingContext c = ctx(0.06, 5, ISSUE.plusDays(60));
        PriceResult p = PriceFromYield.price(c, 0.055, Compounding.PERIODIC, null);
        double y = YieldSolver.solve(c, p.clean(), YieldSolver.PriceType.CLEAN, Compounding.PERIODIC, null).yield();
        assertThat(y).isCloseTo(0.055, within(1e-8));
    }
}
