package com.yubiquant.engine.pricing;

import com.yubiquant.engine.error.EngineException;

import java.util.function.DoubleUnaryOperator;

/**
 * Safeguarded Newton-Raphson. Keeps a sign-changing bracket [lo, hi]; a Newton step that leaves the
 * bracket, or a derivative with |f'| below {@link #MIN_DERIVATIVE}, is replaced by bisection, so the
 * method always converges for a continuous f with a root in the bracket. Used by the YTM and Z-spread solvers.
 */
public final class BracketedNewtonSolver {
    public static final double MIN_DERIVATIVE = 1e-14;

    public record Result(double root, int iterations) {}

    private BracketedNewtonSolver() {}

    /**
     * @param f       function whose root is sought
     * @param df      its derivative
     * @param tolF    convergence when |f(x)| <= tolF (or the bracket collapses to adjacent doubles)
     * @throws EngineException.NoYieldSolutionException when f(lo) and f(hi) have the same sign or no convergence
     */
    public static Result solve(DoubleUnaryOperator f, DoubleUnaryOperator df, double lo, double hi, double x0,
                               double tolF, int maxIter) {
        double flo = f.applyAsDouble(lo);
        double fhi = f.applyAsDouble(hi);
        if (flo == 0.0) return new Result(lo, 0);
        if (fhi == 0.0) return new Result(hi, 0);
        if (Double.isNaN(flo) || Double.isNaN(fhi) || Math.signum(flo) == Math.signum(fhi)) {
            throw new EngineException.NoYieldSolutionException("no root in bracket [" + lo + ", " + hi + "]");
        }
        double x = (x0 > lo && x0 < hi) ? x0 : 0.5 * (lo + hi);
        for (int i = 1; i <= maxIter; i++) {
            double fx = f.applyAsDouble(x);
            if (Math.abs(fx) <= tolF) {
                return new Result(x, i);
            }
            if (Math.signum(fx) == Math.signum(flo)) {
                lo = x;
                flo = fx;
            } else {
                hi = x;
            }
            if (hi - lo <= 2 * Math.ulp(Math.max(Math.abs(lo), Math.abs(hi)))) {
                return new Result(x, i);
            }
            double d = df.applyAsDouble(x);
            double next = Double.NaN;
            if (Double.isFinite(d) && Math.abs(d) >= MIN_DERIVATIVE && Double.isFinite(fx)) {
                next = x - fx / d;
            }
            if (!(next > lo && next < hi)) {
                next = 0.5 * (lo + hi);
            }
            x = next;
        }
        throw new EngineException.NoYieldSolutionException("solver did not converge in " + maxIter + " iterations");
    }
}
