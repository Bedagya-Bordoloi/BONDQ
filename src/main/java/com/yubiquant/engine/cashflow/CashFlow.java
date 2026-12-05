package com.yubiquant.engine.cashflow;

import com.yubiquant.engine.daycount.ReferencePeriod;

import java.time.LocalDate;

/**
 * One payment, per 100 face. {@code rate} is the annual coupon rate applied to the period
 * (fixed coupon, or projected forward + spread for floaters); {@code yearFraction} is the accrual
 * fraction under the bond's day count.
 */
public record CashFlow(
        LocalDate accrualStart,
        LocalDate accrualEnd,
        LocalDate paymentDate,
        double yearFraction,
        double rate,
        double couponAmount,
        double principalAmount,
        CashFlowType type,
        boolean stub,
        StubRule stubRule,
        LocalDate referenceStart,
        LocalDate referenceEnd) {

    public double amount() {
        return couponAmount + principalAmount;
    }

    public ReferencePeriod referencePeriod() {
        return new ReferencePeriod(referenceStart, referenceEnd);
    }
}
