package com.yubiquant.engine.pricing;

import com.yubiquant.engine.error.EngineException;

/** How a yield converts to a discount factor. PERIODIC compounds at the bond's coupon frequency. */
public enum Compounding {
    PERIODIC,
    ANNUAL,
    CONTINUOUS;

    /** Number of compounding periods per year, or 0 for continuous. */
    public int periodsPerYear(int couponFrequency) {
        return switch (this) {
            case PERIODIC -> couponFrequency;
            case ANNUAL -> 1;
            case CONTINUOUS -> 0;
        };
    }

    /** Discount factor for time t (years). */
    public double discountFactor(double y, double t, int couponFrequency) {
        int n = periodsPerYear(couponFrequency);
        if (n == 0) {
            return Math.exp(-y * t);
        }
        double base = 1.0 + y / n;
        if (!(base > 0.0)) {
            throw new EngineException.InvalidTermsException("yield " + y + " is at or below -" + n + " for " + this + " compounding");
        }
        return Math.pow(base, -n * t);
    }

    /** dDF/dy divided by DF, i.e. -t / (1 + y/n), or -t for continuous. */
    public double logDerivative(double y, double t, int couponFrequency) {
        int n = periodsPerYear(couponFrequency);
        return n == 0 ? -t : -t / (1.0 + y / n);
    }

    /** d2DF/dy2 divided by DF: t (t + 1/n) / (1 + y/n)^2, or t^2 for continuous. */
    public double logSecondDerivative(double y, double t, int couponFrequency) {
        int n = periodsPerYear(couponFrequency);
        if (n == 0) {
            return t * t;
        }
        double base = 1.0 + y / n;
        return t * (t + 1.0 / n) / (base * base);
    }

    /** Lower bound of the yield bracket: keeps 1 + y/n at least 0.01. */
    public double minYield(int couponFrequency) {
        int n = periodsPerYear(couponFrequency);
        return n == 0 ? -1.0 : -0.99 * n + 1e-6;
    }
}
