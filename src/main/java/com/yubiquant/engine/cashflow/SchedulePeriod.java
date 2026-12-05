package com.yubiquant.engine.cashflow;

import java.time.LocalDate;

/** Unadjusted accrual period with its (possibly notional) reference period. */
public record SchedulePeriod(LocalDate start, LocalDate end, LocalDate refStart, LocalDate refEnd, StubRule stubRule) {
}
