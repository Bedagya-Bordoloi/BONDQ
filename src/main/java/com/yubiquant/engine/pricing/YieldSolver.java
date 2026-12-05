package com.yubiquant.engine.pricing;

import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.trace.CalculationTrace;

import java.math.BigDecimal;

/**
 * Yield to maturity from a clean or dirty price. Bracket [minYield, 10.0] where minYield keeps
 * 1 + y/n >= 0.01 (-0.99*f + 1e-6 for periodic compounding). Price is strictly decreasing in y for
 * positive flows, so a solution exists iff P(10) <= target <= P(minYield); otherwise NO_YIELD_SOLUTION.
 * Tolerance 1e-12 on price, max 200 iterations.
 */
public final class YieldSolver {
    public static final double MAX_YIELD = 10.0;
    public static final double PRICE_TOLERANCE = 1e-12;
    public static final int MAX_ITERATIONS = 200;

    public enum PriceType { CLEAN, DIRTY }

    public record YieldResult(double yield, int iterations, double targetDirty) {}

    private YieldSolver() {}

    public static YieldResult solve(PricingContext c, BigDecimal price, PriceType type, Compounding comp, CalculationTrace trace) {
        if (price == null || price.signum() <= 0) {
            throw new EngineException.NoYieldSolutionException("price must be positive, got " + price);
        }
        BigDecimal dirtyBd = type == PriceType.CLEAN ? price.add(c.accrued(), NumericPolicy.MC) : price;
        double target = dirtyBd.doubleValue();
        if (!(target > 0)) {
            throw new EngineException.NoYieldSolutionException("dirty price must be positive, got " + dirtyBd);
        }
        int f = c.terms().frequency();
        double lo = comp.minYield(f);
        double pLo = PriceFromYield.dirty(c, lo, comp);
        double pHi = PriceFromYield.dirty(c, MAX_YIELD, comp);
        if (target > pLo || target < pHi) {
            throw new EngineException.NoYieldSolutionException("dirty price " + target + " outside attainable range ["
                    + pHi + ", " + pLo + "] for yields in [" + lo + ", " + MAX_YIELD + "] (undiscounted sum "
                    + c.undiscountedSum() + ")");
        }
        double guess = c.terms().couponRate() > 0 ? c.terms().couponRate() : 0.05;
        BracketedNewtonSolver.Result r = BracketedNewtonSolver.solve(
                y -> PriceFromYield.dirty(c, y, comp) - target,
                y -> PriceFromYield.derivative(c, y, comp),
                lo, MAX_YIELD, guess, PRICE_TOLERANCE, MAX_ITERATIONS);
        CalculationTrace.add(trace, "ytm", "target dirty=" + target + " bracket=[" + lo + "," + MAX_YIELD + "] y="
                + r.root() + " iterations=" + r.iterations());
        return new YieldResult(r.root(), r.iterations(), target);
    }
}
