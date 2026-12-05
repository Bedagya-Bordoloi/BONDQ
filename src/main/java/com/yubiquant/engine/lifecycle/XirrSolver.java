package com.yubiquant.engine.lifecycle;

import com.yubiquant.engine.pricing.NumericPolicy;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Comparator;
import java.util.List;

/**
 * Deterministic XIRR solver using ACT/365F day count from the earliest cashflow date.
 * Uses multiple starting guesses, safeguarded Newton-Raphson, and bracketing bisection fallback,
 * plus sign-change inspection for multiple-root ambiguity detection.
 */
public final class XirrSolver {

    private static final double[] INITIAL_GUESSES = {0.07, 0.0, 0.12, -0.10, 0.25, -0.30, 0.50};
    private static final double TOL = 1e-10;
    private static final int MAX_ITER = 200;
    private static final double MIN_RATE = -0.9999;
    private static final double MAX_RATE = 10.0;

    public enum Status {
        CONVERGED,
        NO_SOLUTION,
        INSUFFICIENT_CASHFLOWS,
        SAME_SIGN_CASHFLOWS
    }

    public record XirrResult(
            BigDecimal rate,
            Status status,
            int iterations,
            boolean multipleRootsPossible,
            String message
    ) {}

    private XirrSolver() {}

    public static XirrResult solve(List<DatedCashFlow> flows) {
        if (flows == null || flows.size() < 2) {
            return new XirrResult(null, Status.INSUFFICIENT_CASHFLOWS, 0, false,
                    "At least two dated cashflows are required for XIRR.");
        }
        boolean hasPositive = false;
        boolean hasNegative = false;
        for (DatedCashFlow cf : flows) {
            int s = cf.amount().signum();
            if (s > 0) hasPositive = true;
            if (s < 0) hasNegative = true;
        }
        if (!hasPositive || !hasNegative) {
            return new XirrResult(null, Status.SAME_SIGN_CASHFLOWS, 0, false,
                    "XIRR requires at least one negative (outflow) and one positive (inflow) cashflow.");
        }

        List<DatedCashFlow> sorted = flows.stream()
                .filter(cf -> cf.amount().signum() != 0)
                .sorted(Comparator.comparing(DatedCashFlow::date))
                .toList();
        if (sorted.size() < 2) {
            return new XirrResult(null, Status.INSUFFICIENT_CASHFLOWS, 0, false,
                    "Fewer than two non-zero cashflows.");
        }

        LocalDate baseDate = sorted.get(0).date();
        int n = sorted.size();
        double[] amounts = new double[n];
        double[] years = new double[n];
        for (int i = 0; i < n; i++) {
            amounts[i] = sorted.get(i).amount().doubleValue();
            years[i] = ChronoUnit.DAYS.between(baseDate, sorted.get(i).date()) / 365.0;
        }

        boolean multipleRootsPossible = countSignChanges(amounts) > 1;

        // 1. Try safeguarded Newton-Raphson from multiple starting guesses
        for (double guess : INITIAL_GUESSES) {
            double r = guess;
            for (int iter = 1; iter <= MAX_ITER; iter++) {
                double f = npv(r, amounts, years);
                if (Math.abs(f) < TOL) {
                    return new XirrResult(
                            NumericPolicy.round(r, NumericPolicy.YIELD_SCALE),
                            Status.CONVERGED,
                            iter,
                            multipleRootsPossible,
                            multipleRootsPossible
                                    ? "Converged (note: multiple sign changes in cashflows; multiple IRR roots may exist)."
                                    : "Converged via Newton-Raphson."
                    );
                }
                double df = dNpv(r, amounts, years);
                if (!Double.isFinite(df) || Math.abs(df) < 1e-14) {
                    break;
                }
                double next = r - f / df;
                if (!Double.isFinite(next) || next <= MIN_RATE || next > MAX_RATE) {
                    break;
                }
                if (Math.abs(next - r) < TOL && Math.abs(npv(next, amounts, years)) < 1e-7) {
                    return new XirrResult(
                            NumericPolicy.round(next, NumericPolicy.YIELD_SCALE),
                            Status.CONVERGED,
                            iter,
                            multipleRootsPossible,
                            multipleRootsPossible
                                    ? "Converged (note: multiple sign changes in cashflows; multiple IRR roots may exist)."
                                    : "Converged via Newton-Raphson."
                    );
                }
                r = next;
            }
        }

        // 2. Bracketing grid search + bisection fallback
        double[] grid = {-0.95, -0.75, -0.5, -0.25, -0.1, -0.02, 0.0, 0.03, 0.07, 0.12, 0.25, 0.5, 1.0, 2.0, 5.0, 9.5};
        for (int i = 0; i < grid.length - 1; i++) {
            double lo = grid[i];
            double hi = grid[i + 1];
            double fLo = npv(lo, amounts, years);
            double fHi = npv(hi, amounts, years);
            if (Double.isFinite(fLo) && Double.isFinite(fHi) && fLo * fHi <= 0.0) {
                for (int iter = 1; iter <= MAX_ITER; iter++) {
                    double mid = 0.5 * (lo + hi);
                    double fMid = npv(mid, amounts, years);
                    if (Math.abs(fMid) < TOL || (hi - lo) < TOL) {
                        return new XirrResult(
                                NumericPolicy.round(mid, NumericPolicy.YIELD_SCALE),
                                Status.CONVERGED,
                                iter,
                                multipleRootsPossible,
                                "Converged via bisection fallback."
                        );
                    }
                    if (fLo * fMid <= 0.0) {
                        hi = mid;
                        fHi = fMid;
                    } else {
                        lo = mid;
                        fLo = fMid;
                    }
                }
            }
        }

        return new XirrResult(null, Status.NO_SOLUTION, MAX_ITER, multipleRootsPossible,
                "No real XIRR root found in (" + MIN_RATE + ", " + MAX_RATE + "].");
    }

    private static double npv(double r, double[] amounts, double[] years) {
        double base = 1.0 + r;
        if (base <= 0.0) return Double.NaN;
        double sum = 0.0;
        for (int i = 0; i < amounts.length; i++) {
            sum += amounts[i] * Math.pow(base, -years[i]);
        }
        return sum;
    }

    private static double dNpv(double r, double[] amounts, double[] years) {
        double base = 1.0 + r;
        if (base <= 0.0) return Double.NaN;
        double sum = 0.0;
        for (int i = 0; i < amounts.length; i++) {
            sum -= years[i] * amounts[i] * Math.pow(base, -years[i] - 1.0);
        }
        return sum;
    }

    private static int countSignChanges(double[] amounts) {
        int changes = 0;
        int prevSign = 0;
        for (double a : amounts) {
            int s = Double.compare(a, 0.0);
            if (s != 0) {
                if (prevSign != 0 && s != prevSign) {
                    changes++;
                }
                prevSign = s;
            }
        }
        return changes;
    }
}
