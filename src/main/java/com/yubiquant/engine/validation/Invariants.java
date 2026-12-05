package com.yubiquant.engine.validation;

import com.yubiquant.engine.cashflow.CashFlow;
import com.yubiquant.engine.error.EngineException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Runtime checks executed on every valuation. A schedule failure is a user-facing INVALID_SCHEDULE;
 * a price failure is an engine bug and raises INVARIANT_VIOLATION (never silently returned).
 */
public final class Invariants {
    private Invariants() {}

    /** I8: dates strictly increasing, no duplicates, principal exactly once, accrual periods contiguous. */
    public static void checkSchedule(List<CashFlow> flows) {
        if (flows.isEmpty()) {
            throw new EngineException.InvalidScheduleException("empty schedule");
        }
        int principals = 0;
        for (int i = 0; i < flows.size(); i++) {
            CashFlow cf = flows.get(i);
            if (!cf.accrualStart().isBefore(cf.accrualEnd())) {
                throw new EngineException.InvalidScheduleException("accrual period " + i + " is empty or reversed: "
                        + cf.accrualStart() + " .. " + cf.accrualEnd());
            }
            if (!Double.isFinite(cf.amount()) || !Double.isFinite(cf.yearFraction())) {
                throw new EngineException.InvalidScheduleException("non-finite cash flow at index " + i);
            }
            if (cf.principalAmount() != 0.0) {
                principals++;
            }
            if (i > 0) {
                CashFlow prev = flows.get(i - 1);
                if (!prev.paymentDate().isBefore(cf.paymentDate())) {
                    throw new EngineException.InvalidScheduleException("payment dates not strictly increasing at index " + i
                            + ": " + prev.paymentDate() + " then " + cf.paymentDate());
                }
                if (!prev.accrualEnd().equals(cf.accrualStart())) {
                    throw new EngineException.InvalidScheduleException("accrual periods not contiguous at index " + i);
                }
            }
        }
        if (principals != 1) {
            throw new EngineException.InvalidScheduleException("principal must be paid exactly once, found " + principals);
        }
    }

    /** I1 and I10 on an assembled price. */
    public static void checkPrice(BigDecimal dirty, BigDecimal clean, BigDecimal accrued) {
        if (dirty.compareTo(clean.add(accrued)) != 0) {
            throw new EngineException.InvariantViolationException("I1 violated: dirty " + dirty + " != clean " + clean + " + accrued " + accrued);
        }
    }

    /** I10: nothing non-finite ever leaves the engine. */
    public static double finite(String what, double v) {
        if (!Double.isFinite(v)) {
            throw new EngineException.InvariantViolationException("non-finite " + what + ": " + v);
        }
        return v;
    }

    /** I9: every discounted flow pays strictly after settlement. */
    public static void checkAfterSettlement(LocalDate settlement, LocalDate[] payDates) {
        for (LocalDate d : payDates) {
            if (!d.isAfter(settlement)) {
                throw new EngineException.InvariantViolationException("I9 violated: flow on " + d + " not after settlement " + settlement);
            }
        }
    }
}
