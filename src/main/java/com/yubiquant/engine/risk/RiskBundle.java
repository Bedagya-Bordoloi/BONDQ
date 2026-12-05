package com.yubiquant.engine.risk;

/**
 * Per 100 face unless stated. {@code dv01Notional} scales DV01 to the bond's face value.
 * {@code yieldElasticityOfPrice} = (dP/dy)(y/P) = -ModifiedDuration * y (Layer A elasticity).
 */
public record RiskBundle(
        double yield,
        double dirtyPrice,
        double macaulayDuration,
        double modifiedDuration,
        double convexity,
        double dv01,
        double dv01Notional,
        double dv01FiniteDifference,
        double yieldElasticityOfPrice,
        ShockTable shockTable) {
}
