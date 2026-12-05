package com.yubiquant.engine.error;

/** Stable, externally visible error codes. Never renumber or rename; clients key on these strings. */
public enum ErrorCode {
    INVALID_SCHEDULE,
    INVALID_TERMS,
    NO_YIELD_SOLUTION,
    CURVE_RANGE_EXCEEDED,
    STALE_SNAPSHOT,
    MISSING_REFERENCE_PERIOD,
    DEMAND_FIT_REJECTED,
    BATCH_TOO_LARGE,
    REPLAY_MISMATCH,
    /** Bean-validation failure at the API boundary. */
    VALIDATION_FAILED,
    /** Unknown valuation id. */
    NOT_FOUND,
    /** Per-item batch timeout. */
    TIMEOUT,
    /** A runtime invariant check failed; indicates an engine bug, never user error. */
    INVARIANT_VIOLATION
}
