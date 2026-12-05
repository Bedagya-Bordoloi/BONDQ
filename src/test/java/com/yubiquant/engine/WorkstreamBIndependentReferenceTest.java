package com.yubiquant.engine;

import com.yubiquant.engine.calendar.BusinessDayConvention;
import com.yubiquant.engine.calendar.WeekendOnlyCalendar;
import com.yubiquant.engine.cashflow.CashFlowGenerator;
import com.yubiquant.engine.daycount.DayCountConvention;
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
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Workstream B: Independent analytical cashflow, accrued interest, discount-factor,
 * clean/dirty price, and yield verification without reusing BONDQ pricing helpers.
 */
class WorkstreamBIndependentReferenceTest {

    @Test
    void independentAnalyticalReferenceMatchesBondqAcrossConventions() {
        LocalDate issue = LocalDate.of(2025, 1, 15);
        LocalDate maturity = LocalDate.of(2030, 1, 15);
        LocalDate settle = LocalDate.of(2026, 9, 20);
        double coupon = 0.08;
        int freq = 2;
        double face = 100.0;
        double[] yields = {-0.01, 0.0001, 0.0725, 0.25};

        DayCountConvention[] conventions = {
                DayCountConvention.ACT_365F,
                DayCountConvention.ACT_360,
                DayCountConvention.THIRTY_E_360,
                DayCountConvention.THIRTY_360_US
        };

        for (DayCountConvention dcc : conventions) {
            double maxCleanDiff = 0.0;
            double maxDirtyDiff = 0.0;
            double maxAccruedDiff = 0.0;
            double maxYieldDiffBps = 0.0;

            BondTerms terms = BondTerms.fixed("IND-" + dcc.name(), coupon, freq, issue, maturity, dcc);
            PricingContext ctx = PricingContext.build(terms,
                    CashFlowGenerator.generate(Bond.of(terms), WeekendOnlyCalendar.INSTANCE), settle);

            // Independent coupon schedule: 15-Jul-2025 .. 15-Jan-2030
            List<LocalDate> payDates = new ArrayList<>();
            LocalDate d = issue.plusMonths(6);
            while (!d.isAfter(maturity)) {
                payDates.add(d);
                d = d.plusMonths(6);
            }
            LocalDate prevCoupon = payDates.stream().filter(p -> !p.isAfter(settle)).reduce((a, b) -> b).orElse(issue);
            double indAccrued = face * coupon * independentYearFraction(prevCoupon, settle, dcc);

            for (double y : yields) {
                double indDirty = 0.0;
                LocalDate prevPd = issue;
                for (LocalDate pd : payDates) {
                    if (!pd.isAfter(settle)) {
                        prevPd = pd;
                        continue;
                    }
                    double yfPeriod = independentYearFraction(prevPd, pd, dcc);
                    double cf = face * coupon * yfPeriod + (pd.equals(maturity) ? face : 0.0);
                    double t = independentYearFraction(settle, pd, dcc);
                    double df = Math.pow(1.0 + y / freq, -freq * t);
                    indDirty += cf * df;
                    prevPd = pd;
                }
                double indClean = indDirty - indAccrued;

                var bqPrice = PriceFromYield.price(ctx, y, Compounding.PERIODIC, new CalculationTrace());
                var bqYield = YieldSolver.solve(ctx, BigDecimal.valueOf(indClean),
                        YieldSolver.PriceType.CLEAN, Compounding.PERIODIC, new CalculationTrace());

                maxDirtyDiff = Math.max(maxDirtyDiff, Math.abs(bqPrice.dirty().doubleValue() - indDirty));
                maxAccruedDiff = Math.max(maxAccruedDiff, Math.abs(bqPrice.accrued().doubleValue() - indAccrued));
                maxCleanDiff = Math.max(maxCleanDiff, Math.abs(bqPrice.clean().doubleValue() - indClean));
                maxYieldDiffBps = Math.max(maxYieldDiffBps, Math.abs(bqYield.yield() - y) * 10_000.0);
            }

            System.out.printf("INDEPENDENT_REF[%s]: maxCleanDiff=%.2e maxDirtyDiff=%.2e maxAccruedDiff=%.2e maxYieldBps=%.2e%n",
                    dcc.name(), maxCleanDiff, maxDirtyDiff, maxAccruedDiff, maxYieldDiffBps);
            assertThat(maxDirtyDiff).isLessThan(1e-6);
            assertThat(maxAccruedDiff).isLessThan(1e-6);
            assertThat(maxCleanDiff).isLessThan(1e-6);
            assertThat(maxYieldDiffBps).isLessThan(1e-4);
        }

        // Zero-coupon analytical check: P = 100 / (1 + y/2)^(2*t), accrued = 0
        BondTerms zero = new BondTerms("IND-ZERO", BondType.ZERO, BigDecimal.valueOf(100), 0.0, 2,
                issue, maturity, DayCountConvention.ACT_365F, BusinessDayConvention.UNADJUSTED,
                WeekendOnlyCalendar.ID, false, false, null, null, 0, 0.0, null);
        PricingContext zCtx = PricingContext.build(zero,
                CashFlowGenerator.generate(Bond.of(zero), WeekendOnlyCalendar.INSTANCE), settle);
        double tZero = ChronoUnit.DAYS.between(settle, maturity) / 365.0;
        double zRef = 100.0 * Math.pow(1.0 + 0.07 / 2.0, -2.0 * tZero);
        var zBq = PriceFromYield.price(zCtx, 0.07, Compounding.PERIODIC, new CalculationTrace());
        assertThat(Math.abs(zBq.clean().doubleValue() - zRef)).isLessThan(1e-6);
        assertThat(zBq.accrued()).isEqualByComparingTo("0.00000000");
    }

    private static double independentYearFraction(LocalDate d1, LocalDate d2, DayCountConvention dcc) {
        return switch (dcc) {
            case ACT_365F -> ChronoUnit.DAYS.between(d1, d2) / 365.0;
            case ACT_360 -> ChronoUnit.DAYS.between(d1, d2) / 360.0;
            case THIRTY_E_360 -> {
                int dd1 = Math.min(d1.getDayOfMonth(), 30);
                int dd2 = Math.min(d2.getDayOfMonth(), 30);
                yield ((d2.getYear() - d1.getYear()) * 360.0 + (d2.getMonthValue() - d1.getMonthValue()) * 30.0 + (dd2 - dd1)) / 360.0;
            }
            case THIRTY_360_US -> {
                int dd1 = d1.getDayOfMonth() == 31 ? 30 : d1.getDayOfMonth();
                int dd2 = (d2.getDayOfMonth() == 31 && dd1 == 30) ? 30 : d2.getDayOfMonth();
                yield ((d2.getYear() - d1.getYear()) * 360.0 + (d2.getMonthValue() - d1.getMonthValue()) * 30.0 + (dd2 - dd1)) / 360.0;
            }
            default -> throw new IllegalArgumentException("Unsupported in independent test: " + dcc);
        };
    }
}
