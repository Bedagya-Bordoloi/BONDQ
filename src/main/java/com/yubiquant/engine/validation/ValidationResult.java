package com.yubiquant.engine.validation;

/** Outcome of one invariant check over a sample. */
public record ValidationResult(String invariant, boolean passed, int checked, String detail) {
    public static ValidationResult pass(String invariant, int checked) {
        return new ValidationResult(invariant, true, checked, "ok");
    }

    public static ValidationResult fail(String invariant, int checked, String detail) {
        return new ValidationResult(invariant, false, checked, detail);
    }
}
