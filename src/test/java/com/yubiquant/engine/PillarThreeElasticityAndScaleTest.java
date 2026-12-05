package com.yubiquant.engine;

import com.yubiquant.engine.calendar.WeekendOnlyCalendar;
import com.yubiquant.engine.cashflow.CashFlowGenerator;
import com.yubiquant.engine.daycount.DayCountConvention;
import com.yubiquant.engine.demand.ClearingPriceSolver;
import com.yubiquant.engine.demand.DemandRow;
import com.yubiquant.engine.demand.ElasticityEstimator;
import com.yubiquant.engine.demand.ElasticityFit;
import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.instrument.Bond;
import com.yubiquant.engine.instrument.BondTerms;
import com.yubiquant.engine.pricing.Compounding;
import com.yubiquant.engine.pricing.PriceFromYield;
import com.yubiquant.engine.pricing.PricingContext;
import com.yubiquant.engine.risk.RiskCalculator;
import com.yubiquant.engine.trace.CalculationTrace;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class PillarThreeElasticityAndScaleTest {

    @Test
    void priceElasticityOfDemandMonotonicityShocksAndValidation() {
        // Synthetic scenario-based demand schedule: Q(P) = 10000 * (P/100)^(-1.8)
        List<DemandRow> rows = List.of(
                new DemandRow(95.0, 10000.0 * Math.pow(95.0 / 100.0, -1.8)),
                new DemandRow(98.0, 10000.0 * Math.pow(98.0 / 100.0, -1.8)),
                new DemandRow(100.0, 10000.0),
                new DemandRow(103.0, 10000.0 * Math.pow(103.0 / 100.0, -1.8)),
                new DemandRow(106.0, 10000.0 * Math.pow(106.0 / 100.0, -1.8))
        );
        ElasticityFit fit = ElasticityEstimator.fit(rows, ElasticityEstimator.DEFAULT_MIN_R_SQUARED);
        assertThat(fit.elasticity()).isCloseTo(1.8, org.assertj.core.data.Offset.offset(1e-6));
        assertThat(fit.rSquared()).isCloseTo(1.0, org.assertj.core.data.Offset.offset(1e-6));

        // Monotonicity for positive elasticity: higher price => strictly lower demand
        assertThat(fit.quantityAt(95.0)).isGreaterThan(fit.quantityAt(100.0));
        assertThat(fit.quantityAt(100.0)).isGreaterThan(fit.quantityAt(105.0));

        // Clearing price & low-liquidity shock
        var clearNormal = ClearingPriceSolver.solve(fit, 8000.0, 4000.0);
        var clearTight = ClearingPriceSolver.solve(fit, 4000.0, 2000.0);
        assertThat(clearTight.clearingPrice()).isGreaterThan(clearNormal.clearingPrice());

        // Zero / negative prices rejected cleanly
        assertThatThrownBy(() -> ElasticityEstimator.fit(List.of(
                new DemandRow(0.0, 100.0), new DemandRow(100.0, 90.0),
                new DemandRow(101.0, 85.0), new DemandRow(102.0, 80.0)), 0.6))
                .isInstanceOf(EngineException.FitRejectedException.class);
        assertThatThrownBy(() -> ClearingPriceSolver.solve(fit, -10.0, null))
                .isInstanceOf(EngineException.InvalidTermsException.class);
    }

    @Test
    void scaleBenchmark1k10k100kPositions() {
        BondTerms template = BondTerms.fixed("SCALE-BENCH", 0.075, 2,
                LocalDate.of(2024, 1, 15), LocalDate.of(2034, 1, 15), DayCountConvention.ACT_365F);
        LocalDate settle = LocalDate.of(2026, 12, 7);
        PricingContext ctx = PricingContext.build(template,
                CashFlowGenerator.generate(Bond.of(template), WeekendOnlyCalendar.INSTANCE), settle);

        // Warmup JIT
        for (int i = 0; i < 2000; i++) {
            PriceFromYield.price(ctx, 0.072, Compounding.PERIODIC, null);
            RiskCalculator.compute(ctx, 0.072, Compounding.PERIODIC, BigDecimal.valueOf(100), null);
        }

        int[] scales = {1_000, 10_000, 100_000};
        for (int n : scales) {
            System.gc();
            long memBefore = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
            long t0 = System.nanoTime();
            double sumDirty = 0.0;
            for (int i = 0; i < n; i++) {
                double y = 0.065 + (i % 50) * 0.0002;
                var p = PriceFromYield.price(ctx, y, Compounding.PERIODIC, null);
                var r = RiskCalculator.compute(ctx, y, Compounding.PERIODIC, BigDecimal.valueOf(100), null);
                sumDirty += p.dirty().doubleValue() + r.dv01();
            }
            long elapsedNs = System.nanoTime() - t0;
            long memAfter = Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory();
            double ms = elapsedNs / 1_000_000.0;
            double opsPerSec = n / (elapsedNs / 1_000_000_000.0);
            double heapDeltaMb = (memAfter - memBefore) / (1024.0 * 1024.0);
            System.out.printf("SCALE_%d: timeMs=%.2f throughput=%.0f pos/s heapDeltaMB=%.2f chk=%.2f%n",
                    n, ms, opsPerSec, heapDeltaMb, sumDirty);
            assertThat(sumDirty).isPositive();
        }
    }
}
