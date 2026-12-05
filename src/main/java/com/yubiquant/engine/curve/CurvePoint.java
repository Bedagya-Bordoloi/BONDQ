package com.yubiquant.engine.curve;

/** A curve pillar: continuously-compounded zero rate for a tenor in calendar days from the snapshot date. */
public record CurvePoint(int tenorDays, double zeroRate) {
    /** ACT/365F time in years. */
    public double timeYears() {
        return tenorDays / 365.0;
    }
}
