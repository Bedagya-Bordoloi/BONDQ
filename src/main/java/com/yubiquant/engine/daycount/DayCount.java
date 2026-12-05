package com.yubiquant.engine.daycount;

import java.time.LocalDate;

/**
 * Year fraction between two dates. {@code refPeriod} is the (possibly notional) coupon period that
 * contains the accrual; only ACT/ACT ICMA requires it. {@code frequency} is coupons per year (0 = unknown).
 * d1 after d2 yields the negative of the swapped fraction.
 */
public interface DayCount {
    double yearFraction(LocalDate d1, LocalDate d2, ReferencePeriod refPeriod, int frequency);

    default double yearFraction(LocalDate d1, LocalDate d2) {
        return yearFraction(d1, d2, null, 0);
    }
}
