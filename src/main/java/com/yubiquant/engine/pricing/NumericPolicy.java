package com.yubiquant.engine.pricing;

import com.yubiquant.engine.validation.Invariants;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;

/**
 * The single place where output rounding happens (rule R5: round once, at the output boundary).
 * See docs/financial_conventions.md section 9 for the full policy table.
 */
public final class NumericPolicy {
    public static final MathContext MC = MathContext.DECIMAL128;
    public static final RoundingMode ROUNDING = RoundingMode.HALF_EVEN;
    public static final int PRICE_SCALE = 8;
    public static final int ACCRUED_SCALE = 8;
    public static final int YIELD_SCALE = 10;
    public static final int RISK_SCALE = 8;
    public static final int ELASTICITY_SCALE = 6;

    private NumericPolicy() {}

    /** Exact binary expansion of the double, then one HALF_EVEN rounding. Deterministic on every JVM. */
    public static BigDecimal round(double v, int scale) {
        Invariants.finite("value", v);
        return new BigDecimal(v).setScale(scale, ROUNDING);
    }

    public static BigDecimal round(BigDecimal v, int scale) {
        return v.setScale(scale, ROUNDING);
    }
}
