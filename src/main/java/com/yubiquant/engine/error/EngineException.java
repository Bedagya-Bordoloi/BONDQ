package com.yubiquant.engine.error;

import java.util.Objects;

/**
 * Root of every failure the engine can raise. Each carries a stable {@link ErrorCode}.
 * The nested subclasses exist so callers and tests can match on type as well as code.
 */
public class EngineException extends RuntimeException {
    private final ErrorCode code;

    public EngineException(ErrorCode code, String message) {
        super(message);
        this.code = Objects.requireNonNull(code, "code");
    }

    public ErrorCode code() {
        return code;
    }

    public static final class ConventionException extends EngineException {
        public ConventionException(ErrorCode code, String message) { super(code, message); }
    }

    public static final class InvalidTermsException extends EngineException {
        public InvalidTermsException(String message) { super(ErrorCode.INVALID_TERMS, message); }
    }

    public static final class InvalidScheduleException extends EngineException {
        public InvalidScheduleException(String message) { super(ErrorCode.INVALID_SCHEDULE, message); }
    }

    public static final class NoYieldSolutionException extends EngineException {
        public NoYieldSolutionException(String message) { super(ErrorCode.NO_YIELD_SOLUTION, message); }
    }

    public static final class CurveRangeExceededException extends EngineException {
        public CurveRangeExceededException(String message) { super(ErrorCode.CURVE_RANGE_EXCEEDED, message); }
    }

    public static final class StaleSnapshotException extends EngineException {
        public StaleSnapshotException(String message) { super(ErrorCode.STALE_SNAPSHOT, message); }
    }

    public static final class FitRejectedException extends EngineException {
        public FitRejectedException(String message) { super(ErrorCode.DEMAND_FIT_REJECTED, message); }
    }

    public static final class InvariantViolationException extends EngineException {
        public InvariantViolationException(String message) { super(ErrorCode.INVARIANT_VIOLATION, message); }
    }
}
