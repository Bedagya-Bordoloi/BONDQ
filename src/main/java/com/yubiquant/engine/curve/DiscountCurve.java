package com.yubiquant.engine.curve;

import com.yubiquant.engine.error.EngineException;

import java.time.LocalDate;
import java.time.temporal.ChronoUnit;

/**
 * A priceable view of an ACTIVE snapshot. DF(t) = exp(-z(t) t), t = ACT/365F years from asOf.
 * Outside the pillar range: CURVE_RANGE_EXCEEDED, unless flat extrapolation of the end zero rate is
 * allowed, in which case {@link #extrapolated(LocalDate)} reports it so the caller can record it in the trace.
 */
public final class DiscountCurve {
    private final CurveSnapshot snapshot;
    private final Interpolator interpolator;
    private final boolean allowFlatExtrapolation;
    private final double[] times;
    private final double[] zeros;

    public DiscountCurve(CurveSnapshot snapshot, InterpolationMethod method, boolean allowFlatExtrapolation) {
        snapshot.requireActive();
        this.snapshot = snapshot;
        this.interpolator = (method == null ? InterpolationMethod.LINEAR_ZERO : method).impl();
        this.allowFlatExtrapolation = allowFlatExtrapolation;
        int n = snapshot.points().size();
        this.times = new double[n];
        this.zeros = new double[n];
        for (int i = 0; i < n; i++) {
            times[i] = snapshot.points().get(i).timeYears();
            zeros[i] = snapshot.points().get(i).zeroRate();
        }
    }

    public CurveSnapshot snapshot() {
        return snapshot;
    }

    public double time(LocalDate d) {
        return ChronoUnit.DAYS.between(snapshot.asOf(), d) / 365.0;
    }

    public boolean extrapolated(LocalDate d) {
        double t = time(d);
        return t > 0 && (t < times[0] || t > times[times.length - 1]);
    }

    public double zeroRate(double t) {
        if (t < times[0] || t > times[times.length - 1]) {
            if (!allowFlatExtrapolation) {
                throw new EngineException.CurveRangeExceededException("t=" + t + "y outside curve range ["
                        + times[0] + ", " + times[times.length - 1] + "] of " + snapshot.versionId());
            }
            return t < times[0] ? zeros[0] : zeros[zeros.length - 1];
        }
        return interpolator.zeroRate(times, zeros, t);
    }

    public double discountFactor(LocalDate d) {
        double t = time(d);
        if (t < 0) {
            throw new EngineException.CurveRangeExceededException("date " + d + " is before curve asOf " + snapshot.asOf());
        }
        if (t == 0.0) {
            return 1.0;
        }
        return Math.exp(-zeroRate(t) * t);
    }
}
