package com.yubiquant.engine.daycount;

import com.yubiquant.engine.error.EngineException;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/**
 * A coupon reference period [start, end]. java.time.Period carries no anchor dates, so the
 * engine uses this record instead (see docs/decisions.md, D-004).
 */
public record ReferencePeriod(LocalDate start, LocalDate end) {
    public ReferencePeriod {
        if (start == null || end == null || !start.isBefore(end)) {
            throw new EngineException.InvalidScheduleException("reference period must satisfy start < end: " + start + " .. " + end);
        }
    }

    public long days() {
        return ChronoUnit.DAYS.between(start, end);
    }
}
