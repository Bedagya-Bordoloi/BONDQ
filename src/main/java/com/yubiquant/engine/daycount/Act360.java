package com.yubiquant.engine.daycount;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/** ACT/360: actual days / 360. */
public final class Act360 implements DayCount {
    @Override
    public double yearFraction(LocalDate d1, LocalDate d2, ReferencePeriod refPeriod, int frequency) {
        return ChronoUnit.DAYS.between(d1, d2) / 360.0;
    }
}
