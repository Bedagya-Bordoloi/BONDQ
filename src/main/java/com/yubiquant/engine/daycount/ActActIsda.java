package com.yubiquant.engine.daycount;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/** ACT/ACT ISDA: split at 1 January boundaries, each piece over 365 or 366 of its own year. */
public final class ActActIsda implements DayCount {
    @Override
    public double yearFraction(LocalDate d1, LocalDate d2, ReferencePeriod refPeriod, int frequency) {
        if (d1.equals(d2)) {
            return 0.0;
        }
        if (d1.isAfter(d2)) {
            return -yearFraction(d2, d1, refPeriod, frequency);
        }
        int y1 = d1.getYear();
        int y2 = d2.getYear();
        if (y1 == y2) {
            return ChronoUnit.DAYS.between(d1, d2) / (double) d1.lengthOfYear();
        }
        double first = ChronoUnit.DAYS.between(d1, LocalDate.of(y1 + 1, 1, 1)) / (double) d1.lengthOfYear();
        double last = ChronoUnit.DAYS.between(LocalDate.of(y2, 1, 1), d2) / (double) d2.lengthOfYear();
        return first + (y2 - y1 - 1) + last;
    }
}
