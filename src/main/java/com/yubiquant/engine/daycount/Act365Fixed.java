package com.yubiquant.engine.daycount;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/** ACT/365F: actual days / 365, leap years ignored. */
public final class Act365Fixed implements DayCount {
    @Override
    public double yearFraction(LocalDate d1, LocalDate d2, ReferencePeriod refPeriod, int frequency) {
        return ChronoUnit.DAYS.between(d1, d2) / 365.0;
    }
}
