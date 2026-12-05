package com.yubiquant.engine.calendar;

import com.yubiquant.engine.error.EngineException;

import java.time.LocalDate;

/**
 * Business-day adjustment. Guarantees (invariant I19): FOLLOWING never moves backwards, PRECEDING never
 * forwards, MODIFIED_FOLLOWING never leaves the original month.
 */
public final class BusinessDayAdjuster {
    private static final int MAX_SCAN_DAYS = 31;

    private BusinessDayAdjuster() {}

    public static LocalDate adjust(LocalDate date, BusinessDayConvention convention, HolidayCalendar cal) {
        return switch (convention) {
            case UNADJUSTED -> date;
            case FOLLOWING -> roll(date, 1, cal);
            case PRECEDING -> roll(date, -1, cal);
            case MODIFIED_FOLLOWING -> {
                LocalDate f = roll(date, 1, cal);
                yield f.getMonth() == date.getMonth() ? f : roll(date, -1, cal);
            }
        };
    }

    private static LocalDate roll(LocalDate date, int step, HolidayCalendar cal) {
        LocalDate d = date;
        for (int i = 0; i <= MAX_SCAN_DAYS; i++) {
            if (cal.isBusinessDay(d)) {
                return d;
            }
            d = d.plusDays(step);
        }
        throw new EngineException.InvalidTermsException("calendar " + cal.id() + " has no business day within "
                + MAX_SCAN_DAYS + " days of " + date);
    }
}
