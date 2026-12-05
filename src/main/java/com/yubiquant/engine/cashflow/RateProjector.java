package com.yubiquant.engine.cashflow;

import java.time.LocalDate;

/** Supplies the index rate (before spread) for a floating coupon period. */
@FunctionalInterface
public interface RateProjector {
    double indexRate(SchedulePeriod period, LocalDate accrualStart, LocalDate accrualEnd, double accrualYearFraction);

    /** Flat projection: every period fixes at {@code rate}. Used for floaters priced off a yield. */
    static RateProjector flat(double rate) {
        return (p, s, e, yf) -> rate;
    }
}
