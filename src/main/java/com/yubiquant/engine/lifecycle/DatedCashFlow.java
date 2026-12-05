package com.yubiquant.engine.lifecycle;

import java.math.BigDecimal;
import java.time.LocalDate;

/** A dated cashflow in currency units (negative = investor outflow, positive = investor inflow). */
public record DatedCashFlow(
        LocalDate date,
        BigDecimal amount,
        String category
) {
    public DatedCashFlow {
        if (date == null) {
            throw new IllegalArgumentException("date is required");
        }
        if (amount == null) {
            throw new IllegalArgumentException("amount is required");
        }
        category = category == null ? "CASHFLOW" : category;
    }

    public DatedCashFlow(LocalDate date, BigDecimal amount) {
        this(date, amount, "CASHFLOW");
    }
}
