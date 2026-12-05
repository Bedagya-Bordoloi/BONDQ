package com.yubiquant.engine.calendar;

import java.time.LocalDate;

/** Weekends only, no holidays. */
public final class WeekendOnlyCalendar implements HolidayCalendar {
    public static final String ID = "WEEKEND";
    public static final WeekendOnlyCalendar INSTANCE = new WeekendOnlyCalendar();

    @Override
    public String id() {
        return ID;
    }

    @Override
    public boolean isHoliday(LocalDate date) {
        return false;
    }
}
