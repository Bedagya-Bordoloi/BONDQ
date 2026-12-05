package com.yubiquant.engine.calendar;

import java.time.LocalDate;

/** How a date that is not a business day is moved. */
public enum BusinessDayConvention {
    UNADJUSTED,
    FOLLOWING,
    MODIFIED_FOLLOWING,
    PRECEDING;

    public LocalDate adjust(LocalDate date, HolidayCalendar calendar) {
        return BusinessDayAdjuster.adjust(date, this, calendar);
    }
}
