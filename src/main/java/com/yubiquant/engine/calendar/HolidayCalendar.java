package com.yubiquant.engine.calendar;

import java.time.DayOfWeek;
import java.time.LocalDate;

/** A business-day calendar: Saturday and Sunday are never business days. */
public interface HolidayCalendar {
    String id();

    boolean isHoliday(LocalDate date);

    default boolean isBusinessDay(LocalDate date) {
        DayOfWeek dow = date.getDayOfWeek();
        return dow != DayOfWeek.SATURDAY && dow != DayOfWeek.SUNDAY && !isHoliday(date);
    }
}
