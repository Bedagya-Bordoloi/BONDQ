package com.yubiquant.api;

import com.yubiquant.application.ReplayService;
import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.error.ErrorCode;
import jakarta.servlet.http.HttpServletRequest;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;

import java.net.URI;
import java.util.List;
import java.util.Map;

/** RFC 7807 problem details: type, title, status, detail, instance, plus "code" (ErrorCode) and "violations". */
@RestControllerAdvice
public class ProblemDetailsHandler {
    private static final Logger LOG = LoggerFactory.getLogger(ProblemDetailsHandler.class);
    private static final String TYPE_BASE = "https://yubiquant.dev/errors/";

    public static HttpStatus status(ErrorCode code) {
        return switch (code) {
            case INVALID_SCHEDULE, INVALID_TERMS, NO_YIELD_SOLUTION, CURVE_RANGE_EXCEEDED, MISSING_REFERENCE_PERIOD,
                 DEMAND_FIT_REJECTED -> HttpStatus.UNPROCESSABLE_ENTITY;
            case STALE_SNAPSHOT, REPLAY_MISMATCH -> HttpStatus.CONFLICT;
            case BATCH_TOO_LARGE -> HttpStatus.PAYLOAD_TOO_LARGE;
            case VALIDATION_FAILED -> HttpStatus.BAD_REQUEST;
            case NOT_FOUND -> HttpStatus.NOT_FOUND;
            case TIMEOUT -> HttpStatus.GATEWAY_TIMEOUT;
            case INVARIANT_VIOLATION -> HttpStatus.INTERNAL_SERVER_ERROR;
        };
    }

    @ExceptionHandler(EngineException.class)
    public ResponseEntity<ProblemDetail> engine(EngineException e, HttpServletRequest req) {
        ProblemDetail pd = problem(e.code(), e.getMessage(), req);
        if (e instanceof ReplayService.ReplayMismatchException m && m.response() != null) {
            pd.setProperty("match", false);
            pd.setProperty("storedOutputHash", m.response().storedOutputHash());
            pd.setProperty("recomputedOutputHash", m.response().recomputedOutputHash());
        }
        if (e.code() == ErrorCode.INVARIANT_VIOLATION) {
            LOG.error("invariant violation on {}", req.getRequestURI(), e);
        }
        return ResponseEntity.status(pd.getStatus()).body(pd);
    }

    @ExceptionHandler(MethodArgumentNotValidException.class)
    public ResponseEntity<ProblemDetail> invalid(MethodArgumentNotValidException e, HttpServletRequest req) {
        ProblemDetail pd = problem(ErrorCode.VALIDATION_FAILED, "request validation failed", req);
        List<Map<String, String>> violations = e.getBindingResult().getAllErrors().stream()
                .map(err -> Map.of(
                        "field", err instanceof org.springframework.validation.FieldError fe ? fe.getField() : err.getObjectName(),
                        "message", String.valueOf(err.getDefaultMessage())))
                .toList();
        pd.setProperty("violations", violations);
        return ResponseEntity.status(pd.getStatus()).body(pd);
    }

    @ExceptionHandler({HttpMessageNotReadableException.class, MethodArgumentTypeMismatchException.class})
    public ResponseEntity<ProblemDetail> unreadable(Exception e, HttpServletRequest req) {
        ProblemDetail pd = problem(ErrorCode.VALIDATION_FAILED, "malformed request: " + rootMessage(e), req);
        pd.setProperty("violations", List.of(Map.of("field", "body", "message", rootMessage(e))));
        return ResponseEntity.status(pd.getStatus()).body(pd);
    }

    @ExceptionHandler(RuntimeException.class)
    public ResponseEntity<ProblemDetail> unexpected(RuntimeException e, HttpServletRequest req) {
        if (e instanceof org.springframework.web.ErrorResponse er) {
            return ResponseEntity.status(er.getStatusCode()).body(er.getBody());
        }
        LOG.error("unexpected failure on {}", req.getRequestURI(), e);
        ProblemDetail pd = problem(ErrorCode.INVARIANT_VIOLATION, "internal error", req);
        return ResponseEntity.status(pd.getStatus()).body(pd);
    }

    private static ProblemDetail problem(ErrorCode code, String detail, HttpServletRequest req) {
        HttpStatus status = status(code);
        ProblemDetail pd = ProblemDetail.forStatusAndDetail(status, detail);
        pd.setType(URI.create(TYPE_BASE + code.name().toLowerCase().replace('_', '-')));
        pd.setTitle(code.name());
        pd.setInstance(URI.create(req.getRequestURI()));
        pd.setProperty("code", code.name());
        return pd;
    }

    private static String rootMessage(Throwable t) {
        Throwable c = t;
        while (c.getCause() != null && c.getCause() != c) c = c.getCause();
        String m = c.getMessage();
        if (m == null) return c.getClass().getSimpleName();
        int nl = m.indexOf('\n');
        return nl > 0 ? m.substring(0, nl) : m;
    }
}
