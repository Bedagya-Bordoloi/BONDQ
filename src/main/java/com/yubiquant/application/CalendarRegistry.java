package com.yubiquant.application;

import com.yubiquant.engine.calendar.FileBackedCalendar;
import com.yubiquant.engine.calendar.HolidayCalendar;
import com.yubiquant.engine.calendar.WeekendOnlyCalendar;
import com.yubiquant.engine.error.EngineException;
import org.springframework.core.io.Resource;
import org.springframework.core.io.support.PathMatchingResourcePatternResolver;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** Loads classpath:calendars/*.txt once at start-up (the I/O the engine itself never does). */
@Component
public class CalendarRegistry {
    private final Map<String, HolidayCalendar> calendars;

    public CalendarRegistry() {
        Map<String, HolidayCalendar> map = new TreeMap<>();
        map.put(WeekendOnlyCalendar.ID, WeekendOnlyCalendar.INSTANCE);
        try {
            for (Resource r : new PathMatchingResourcePatternResolver().getResources("classpath:calendars/*.txt")) {
                String name = r.getFilename();
                if (name == null) continue;
                String id = name.substring(0, name.length() - ".txt".length());
                List<String> lines = new String(r.getInputStream().readAllBytes(), StandardCharsets.UTF_8).lines().toList();
                map.put(id, FileBackedCalendar.parse(id, lines));
            }
        } catch (IOException e) {
            throw new UncheckedIOException("cannot load holiday calendars", e);
        }
        this.calendars = Map.copyOf(map);
    }

    public HolidayCalendar get(String id) {
        HolidayCalendar c = calendars.get(id == null ? WeekendOnlyCalendar.ID : id);
        if (c == null) {
            throw new EngineException.InvalidTermsException("unknown calendar '" + id + "'; known: " + calendars.keySet());
        }
        return c;
    }

    public java.util.Set<String> ids() {
        return calendars.keySet();
    }
}
