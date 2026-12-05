package com.yubiquant.engine.demand;

import com.yubiquant.engine.error.EngineException;

/**
 * Constant-elasticity demand Q(P) = exp(a) * P^(-e), fitted as ln Q = a - e ln P by OLS.
 * {@code arcElasticity} is the midpoint elasticity between the lowest- and highest-price rows (positive).
 */
public record ElasticityFit(double elasticity, double intercept, double rSquared, double standardError, int n,
                            double arcElasticity) {

    public double quantityAt(double price) {
        if (!(price > 0) || !Double.isFinite(price)) {
            throw new EngineException.InvalidTermsException("price must be positive and finite; got " + price);
        }
        if (!(elasticity >= 0) || !Double.isFinite(elasticity) || !Double.isFinite(intercept)) {
            throw new EngineException.FitRejectedException("invalid elasticity fit parameters");
        }
        double logQ = intercept - elasticity * Math.log(price);
        double q = Math.exp(logQ);
        if (!Double.isFinite(q)) {
            throw new EngineException.FitRejectedException("demand quantity overflow for price=" + price);
        }
        return q;
    }

    /** Convenience factory for scenario-based constant-elasticity curve Q(P) = Q0 * (P/P0)^(-e). */
    public static ElasticityFit scenario(double referencePriceP0, double referenceQuantityQ0, double elasticity) {
        if (!(referencePriceP0 > 0) || !(referenceQuantityQ0 > 0) || !(elasticity > 0)
                || !Double.isFinite(referencePriceP0) || !Double.isFinite(referenceQuantityQ0) || !Double.isFinite(elasticity)) {
            throw new EngineException.InvalidTermsException("P0, Q0, and elasticity must be positive and finite");
        }
        double a = Math.log(referenceQuantityQ0) + elasticity * Math.log(referencePriceP0);
        return new ElasticityFit(elasticity, a, Double.NaN, Double.NaN, 0, elasticity);
    }
}
