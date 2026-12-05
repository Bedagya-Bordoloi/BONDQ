package com.yubiquant.engine.demand;

import com.yubiquant.engine.error.EngineException;

import java.util.function.DoubleUnaryOperator;

/**
 * Given supply S and a fitted Q(P) = Q0 (P/P0)^(-e) (with Q0 = exp(a) P0^(-e)):
 * clearing price P* = P0 (Q0/S)^(1/e), computed in log space as exp((a - ln S)/e).
 * Proceeds-maximising price: maximise R(P) = P * min(S, Q(P)) subject to Q(P) >= minSize, i.e.
 * P in [P*, Pmax] with Pmax = exp((a - ln minSize)/e). On that interval R is unimodal (P^(1-e)), so a
 * bounded golden-section search finds the maximum (at P* when e > 1, at Pmax when e < 1).
 */
public final class ClearingPriceSolver {
    private static final double INV_PHI = (Math.sqrt(5) - 1) / 2;

    public record ClearingResult(double clearingPrice, double quantityAtClearing, double proceedsMaxPrice,
                                 double proceedsMaxQuantity, double maxProceeds) {}

    private ClearingPriceSolver() {}

    public static ClearingResult solve(ElasticityFit fit, double supply, Double minSize) {
        if (!(supply > 0) || !Double.isFinite(supply)) {
            throw new EngineException.InvalidTermsException("supply must be positive and finite");
        }
        double min = minSize == null ? supply : minSize;
        if (!(min > 0) || min > supply) {
            throw new EngineException.InvalidTermsException("minSize must be in (0, supply]");
        }
        double e = fit.elasticity();
        double pStar = Math.exp((fit.intercept() - Math.log(supply)) / e);
        double pMax = Math.exp((fit.intercept() - Math.log(min)) / e);
        double lo = pStar;
        double hi = pMax;
        double c = hi - INV_PHI * (hi - lo);
        double d = lo + INV_PHI * (hi - lo);
        for (int i = 0; i < 200 && (hi - lo) > 1e-12 * Math.max(1.0, hi); i++) {
            if (proceeds(fit, supply, c) >= proceeds(fit, supply, d)) {
                hi = d;
            } else {
                lo = c;
            }
            c = hi - INV_PHI * (hi - lo);
            d = lo + INV_PHI * (hi - lo);
        }
        double best = 0.5 * (lo + hi);
        // the optimum of a monotone segment sits on a boundary; compare explicitly so it is exact
        for (double cand : new double[]{pStar, pMax}) {
            if (proceeds(fit, supply, cand) > proceeds(fit, supply, best)) {
                best = cand;
            }
        }
        double q = Math.min(supply, fit.quantityAt(best));
        double[] all = {pStar, pMax, best, q};
        for (double v : all) {
            if (!Double.isFinite(v)) throw new EngineException.FitRejectedException("clearing solution is not finite");
        }
        return new ClearingResult(pStar, fit.quantityAt(pStar), best, q, best * q);
    }

    static double proceeds(ElasticityFit fit, double supply, double p) {
        return p * Math.min(supply, fit.quantityAt(p));
    }

    public enum EquilibriumStatus {
        CONVERGED,
        BOUNDARY,
        TANGENTIAL_ROOT
    }

    public record EquilibriumResult(
            double clearingPrice,
            double demandAtClearing,
            double supplyAtClearing,
            double excessDemandResidual,
            EquilibriumStatus status,
            int iterations,
            boolean multipleRootsDetected,
            String diagnosticNote
    ) {}

    /**
     * Finds equilibrium P* in [pMin, pMax] satisfying Z(P*) = D(P*) - S(P*) = 0.
     * Scans a 64-interval grid to detect interior sign changes (even when endpoints share sign),
     * flags multiple roots, and checks tangential near-zero minima before rejecting.
     */
    public static EquilibriumResult solveEquilibrium(
            ElasticityFit fit,
            DoubleUnaryOperator supplyFn,
            double pMin,
            double pMax) {
        if (fit == null || !(fit.elasticity() >= 0) || !Double.isFinite(fit.intercept())) {
            throw new EngineException.FitRejectedException("valid non-negative-elasticity fit is required");
        }
        if (supplyFn == null) {
            throw new EngineException.InvalidTermsException("supplyFn is required");
        }
        if (!(pMin > 0) || !(pMax > pMin) || !Double.isFinite(pMin) || !Double.isFinite(pMax)) {
            throw new EngineException.InvalidTermsException("invalid price interval [" + pMin + ", " + pMax + "]");
        }

        final int gridSteps = 64;
        double[] xs = new double[gridSteps + 1];
        double[] zs = new double[gridSteps + 1];
        for (int k = 0; k <= gridSteps; k++) {
            double p = pMin + (pMax - pMin) * k / gridSteps;
            xs[k] = p;
            zs[k] = evalExcessDemand(fit, supplyFn, p);
        }

        if (Math.abs(zs[0]) <= 1e-9) {
            double d = fit.quantityAt(pMin);
            return new EquilibriumResult(pMin, d, d - zs[0], zs[0], EquilibriumStatus.BOUNDARY, 0, false, "Lower boundary root");
        }
        if (Math.abs(zs[gridSteps]) <= 1e-9) {
            double d = fit.quantityAt(pMax);
            return new EquilibriumResult(pMax, d, d - zs[gridSteps], zs[gridSteps], EquilibriumStatus.BOUNDARY, 0, false, "Upper boundary root");
        }

        int signChanges = 0;
        int firstBracketIdx = -1;
        int minAbsIdx = 0;
        for (int k = 0; k < gridSteps; k++) {
            if (Math.abs(zs[k + 1]) < Math.abs(zs[minAbsIdx])) {
                minAbsIdx = k + 1;
            }
            if (k > 0 && Math.abs(zs[k]) <= 1e-12 && zs[k - 1] * zs[k + 1] > 0.0) {
                double d = fit.quantityAt(xs[k]);
                return new EquilibriumResult(xs[k], d, d - zs[k], zs[k],
                        EquilibriumStatus.TANGENTIAL_ROOT, 0, false,
                        "Tangential root detected on grid without sign change");
            }
            if (zs[k] * zs[k + 1] < 0.0) {
                signChanges++;
                if (firstBracketIdx < 0) firstBracketIdx = k;
            }
        }

        if (firstBracketIdx >= 0) {
            double lo = xs[firstBracketIdx];
            double hi = xs[firstBracketIdx + 1];
            double zLo = zs[firstBracketIdx];
            int iter = 0;
            for (; iter < 100 && (hi - lo) > 1e-12 * Math.max(1.0, hi); iter++) {
                double mid = 0.5 * (lo + hi);
                double zMid = evalExcessDemand(fit, supplyFn, mid);
                if (Math.abs(zMid) <= 1e-12) {
                    lo = hi = mid;
                    iter++;
                    break;
                }
                if (zLo * zMid <= 0) {
                    hi = mid;
                } else {
                    lo = mid;
                    zLo = zMid;
                }
            }
            double pStar = 0.5 * (lo + hi);
            double dStar = fit.quantityAt(pStar);
            double sStar = evalSupply(supplyFn, pStar);
            double res = dStar - sStar;
            // Guard against discontinuous jump where residual remains large despite sign change
            if (Math.abs(res) > 1e-3 * Math.max(1.0, Math.abs(dStar))) {
                throw new EngineException.FitRejectedException(
                        "DISCONTINUOUS_SUPPLY_NO_ROOT: sign change at P=" + pStar + " but residual=" + res);
            }
            boolean multi = signChanges > 1;
            String note = multi ? "Multiple roots detected on [" + pMin + ", " + pMax + "]; returned lowest bracketed root"
                    : "Unique bracketed root converged";
            return new EquilibriumResult(pStar, dStar, sStar, res, EquilibriumStatus.CONVERGED, iter, multi, note);
        }

        // No sign change: check for tangential root via bounded golden-section minimization of |Z(P)|
        double tLo = minAbsIdx > 0 ? xs[minAbsIdx - 1] : pMin;
        double tHi = minAbsIdx < gridSteps ? xs[minAbsIdx + 1] : pMax;
        double c = tHi - INV_PHI * (tHi - tLo);
        double d = tLo + INV_PHI * (tHi - tLo);
        int tIter = 0;
        for (; tIter < 100 && (tHi - tLo) > 1e-12 * Math.max(1.0, tHi); tIter++) {
            if (Math.abs(evalExcessDemand(fit, supplyFn, c)) <= Math.abs(evalExcessDemand(fit, supplyFn, d))) {
                tHi = d;
            } else {
                tLo = c;
            }
            c = tHi - INV_PHI * (tHi - tLo);
            d = tLo + INV_PHI * (tHi - tLo);
        }
        double pTan = 0.5 * (tLo + tHi);
        double dTan = fit.quantityAt(pTan);
        double sTan = evalSupply(supplyFn, pTan);
        double resTan = dTan - sTan;
        if (Math.abs(resTan) <= 1e-6 * Math.max(1.0, Math.abs(dTan))) {
            return new EquilibriumResult(pTan, dTan, sTan, resTan, EquilibriumStatus.TANGENTIAL_ROOT, tIter, false,
                    "Tangential root detected without sign change");
        }

        String reason = zs[0] < 0
                ? "NO_EQUILIBRIUM_EXCESS_SUPPLY: D(P) < S(P) across [" + pMin + ", " + pMax + "]"
                : "NO_EQUILIBRIUM_EXCESS_DEMAND: D(P) > S(P) across [" + pMin + ", " + pMax + "]";
        throw new EngineException.FitRejectedException(reason);
    }

    private static double evalSupply(DoubleUnaryOperator supplyFn, double p) {
        final double s;
        try {
            s = supplyFn.applyAsDouble(p);
        } catch (RuntimeException ex) {
            throw new EngineException.FitRejectedException("supplyFn threw exception at P=" + p + ": " + ex.getMessage());
        }
        if (!Double.isFinite(s)) {
            throw new EngineException.FitRejectedException("supplyFn returned non-finite value at P=" + p + ": " + s);
        }
        return s;
    }

    private static double evalExcessDemand(ElasticityFit fit, DoubleUnaryOperator supplyFn, double p) {
        double d = fit.quantityAt(p);
        double s = evalSupply(supplyFn, p);
        double z = d - s;
        if (!Double.isFinite(z)) {
            throw new EngineException.FitRejectedException("non-finite excess demand at P=" + p);
        }
        return z;
    }
}
