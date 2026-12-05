package com.yubiquant.engine.lifecycle;

import java.math.BigDecimal;

/**
 * Reinvestment assumption for intermediate coupon cashflows received between purchase and exit.
 * Rate is annualized decimal (e.g., 0.065 = 6.5% p.a.).
 */
public record ReinvestmentAssumption(
        boolean reinvestCoupons,
        BigDecimal annualReinvestmentRate,
        boolean compoundAnnually
) {
    public ReinvestmentAssumption {
        annualReinvestmentRate = annualReinvestmentRate == null ? BigDecimal.ZERO : annualReinvestmentRate;
        if (annualReinvestmentRate.signum() < 0 || annualReinvestmentRate.compareTo(BigDecimal.ONE) > 0) {
            throw new IllegalArgumentException("annualReinvestmentRate must be in [0, 1]");
        }
    }

    public static ReinvestmentAssumption none() {
        return new ReinvestmentAssumption(false, BigDecimal.ZERO, true);
    }

    public static ReinvestmentAssumption atRate(double rate) {
        return new ReinvestmentAssumption(true, BigDecimal.valueOf(rate), true);
    }
}
