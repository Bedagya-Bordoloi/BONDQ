package com.yubiquant.engine.curve;

import com.yubiquant.engine.cashflow.RateProjector;

import java.time.LocalDate;

/**
 * Simple forward rate over an accrual period: F = (DF(start)/DF(end) - 1) / accrual.
 * Periods that started on or before the curve date are already fixed at {@code lastResetRate}.
 */
public final class ForwardRateCalculator {
    private ForwardRateCalculator() {}

    public static double forward(DiscountCurve curve, LocalDate start, LocalDate end, double accrual) {
        return (curve.discountFactor(start) / curve.discountFactor(end) - 1.0) / accrual;
    }

    public static RateProjector projector(DiscountCurve curve, double lastResetRate) {
        LocalDate asOf = curve.snapshot().asOf();
        return (p, s, e, yf) -> s.isAfter(asOf) ? forward(curve, s, e, yf) : lastResetRate;
    }
}
