package com.yubiquant.engine.instrument;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Scheduled call or put option exercise date and price (per 100 face). */
public record CallPutScheduleEntry(
        LocalDate exerciseDate,
        BigDecimal exercisePricePer100
) {
    public CallPutScheduleEntry {
        if (exerciseDate == null) {
            throw new IllegalArgumentException("exerciseDate is required");
        }
        if (exercisePricePer100 == null || exercisePricePer100.signum() <= 0) {
            throw new IllegalArgumentException("exercisePricePer100 must be positive");
        }
    }
}
