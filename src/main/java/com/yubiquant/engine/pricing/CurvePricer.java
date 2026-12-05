package com.yubiquant.engine.pricing;

import com.yubiquant.engine.curve.DiscountCurve;
import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.trace.CalculationTrace;
import com.yubiquant.engine.validation.Invariants;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/**
 * Prices live flows off a discount curve: dirty(settlement) = sum CF_k * DF(pay_k) / DF(settlement).
 * Optional Z-spread s solves sum CF_k * DF(pay_k)/DF(settlement) * exp(-s * tau_k) = market dirty,
 * tau_k = ACT/365F years from settlement, with the same bracketed Newton solver as YTM.
 */
public final class CurvePricer {
    public static final double Z_MIN = -0.5;
    public static final double Z_MAX = 5.0;

    public record CurvePriceResult(PriceResult price, Double zSpread, Integer zIterations, boolean extrapolated) {}

    private CurvePricer() {}

    /** I12: the request may not declare a compounding different from the snapshot's. */
    public static void checkCompounding(Compounding requested, DiscountCurve curve) {
        if (requested != null && requested != curve.snapshot().compounding()) {
            throw new EngineException.InvalidTermsException("compounding mismatch (I12): request " + requested
                    + " vs curve " + curve.snapshot().compounding());
        }
    }

    public static CurvePriceResult price(PricingContext c, DiscountCurve curve, BigDecimal marketDirty, CalculationTrace trace) {
        LocalDate settle = c.settlement();
        double dfSettle = curve.discountFactor(settle);
        int n = c.size();
        double[] dfs = new double[n];
        double[] taus = new double[n];
        boolean extrapolated = curve.extrapolated(settle);
        double dirty = 0.0;
        for (int i = 0; i < n; i++) {
            LocalDate pay = c.payDate(i);
            extrapolated |= curve.extrapolated(pay);
            dfs[i] = curve.discountFactor(pay) / dfSettle;
            taus[i] = ChronoUnit.DAYS.between(settle, pay) / 365.0;
            dirty += c.amount(i) * dfs[i];
        }
        Invariants.finite("curve dirty price", dirty);
        BigDecimal dirty8 = NumericPolicy.round(dirty, NumericPolicy.PRICE_SCALE);
        BigDecimal accrued8 = NumericPolicy.round(c.accrued(), NumericPolicy.ACCRUED_SCALE);
        BigDecimal clean8 = dirty8.subtract(accrued8);
        Invariants.checkPrice(dirty8, clean8, accrued8);
        CalculationTrace.add(trace, "curve", "version=" + curve.snapshot().versionId() + " asOf=" + curve.snapshot().asOf()
                + " dfSettle=" + dfSettle + " extrapolated=" + extrapolated);
        CalculationTrace.add(trace, "assemble", "dirty=" + dirty8 + " clean=" + clean8 + " accrued=" + accrued8);
        PriceResult pr = new PriceResult(dirty8, clean8, accrued8, dirty);
        if (marketDirty == null) {
            return new CurvePriceResult(pr, null, null, extrapolated);
        }
        double target = marketDirty.doubleValue();
        if (!(target > 0)) {
            throw new EngineException.NoYieldSolutionException("market price must be positive");
        }
        BracketedNewtonSolver.Result r = BracketedNewtonSolver.solve(
                s -> zPrice(c, dfs, taus, s) - target,
                s -> {
                    double d = 0.0;
                    for (int i = 0; i < n; i++) d -= taus[i] * c.amount(i) * dfs[i] * Math.exp(-s * taus[i]);
                    return d;
                },
                Z_MIN, Z_MAX, 0.0, YieldSolver.PRICE_TOLERANCE, YieldSolver.MAX_ITERATIONS);
        CalculationTrace.add(trace, "zspread", "target=" + target + " s=" + r.root() + " iterations=" + r.iterations());
        return new CurvePriceResult(pr, r.root(), r.iterations(), extrapolated);
    }

    private static double zPrice(PricingContext c, double[] dfs, double[] taus, double s) {
        double sum = 0.0;
        for (int i = 0; i < dfs.length; i++) sum += c.amount(i) * dfs[i] * Math.exp(-s * taus[i]);
        return sum;
    }
}
