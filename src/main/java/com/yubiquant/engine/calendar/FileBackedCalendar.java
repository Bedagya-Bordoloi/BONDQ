package com.yubiquant.engine.calendar;

import com.yubiquant.engine.error.EngineException;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

/**
 * Weekends plus an explicit holiday list. The engine performs no I/O: the application layer reads the
 * file (classpath resource) and hands its lines to {@link #parse}. Format: one ISO date per line,
 * text after '#' ignored.
 */
public final class FileBackedCalendar implements HolidayCalendar {
    private final String id;
    private final Set<LocalDate> holidays;

    public FileBackedCalendar(String id, Set<LocalDate> holidays) {
        this.id = id;
        this.holidays = Set.copyOf(holidays);
    }

    public static FileBackedCalendar parse(String id, List<String> lines) {
        Set<LocalDate> dates = new TreeSet<>();
        for (String raw : lines) {
            int hash = raw.indexOf('#');
            String line = (hash >= 0 ? raw.substring(0, hash) : raw).trim();
            if (line.isEmpty()) {
                continue;
            }
            try {
                dates.add(LocalDate.parse(line));
            } catch (DateTimeParseException e) {
                throw new EngineException.InvalidTermsException("bad holiday date in calendar " + id + ": " + line);
            }
        }
        return new FileBackedCalendar(id, dates);
    }

    @Override
    public String id() {
        return id;
    }

    @Override
    public boolean isHoliday(LocalDate date) {
        return holidays.contains(date);
    }

    public int size() {
        return holidays.size();
    }
}
