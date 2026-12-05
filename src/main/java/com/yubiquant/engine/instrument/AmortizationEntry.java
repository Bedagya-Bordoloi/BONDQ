package com.yubiquant.engine.instrument;

import java.math.BigDecimal;
import java.time.LocalDate;

/** Scheduled principal amortization entry (principal repaid per 100 initial face). */
public record AmortizationEntry(
        LocalDate paymentDate,
        BigDecimal principalRepaidPer100
) {
    public AmortizationEntry {
        if (paymentDate == null) {
            throw new IllegalArgumentException("paymentDate is required");
        }
        if (principalRepaidPer100 == null || principalRepaidPer100.signum() < 0) {
            throw new IllegalArgumentException("principalRepaidPer100 must be non-negative");
        }
    }
}
