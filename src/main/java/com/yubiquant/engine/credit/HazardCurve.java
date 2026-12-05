package com.yubiquant.engine.credit;

import com.yubiquant.engine.error.EngineException;

import java.util.ArrayList;
import java.util.List;

/**
 * Piecewise-constant hazard rate curve calibrated from a {@link CreditSpreadCurve}
 * and recovery rate R: lambda(t) = max(0, spread(t) / (1 - R)).
 * Enforces survival probability S(t) in [0, 1] and monotonically non-increasing in t.
 */
public final class HazardCurve {

    public record HazardSegment(double endTenorYears, double hazardRate) {}

    private final List<HazardSegment> segments;
    private final double recoveryRate;

    public HazardCurve(List<HazardSegment> segments, double recoveryRate) {
        if (segments == null || segments.isEmpty()) {
            throw new IllegalArgumentException("At least one hazard segment is required");
        }
        if (recoveryRate < 0.0 || recoveryRate >= 1.0) {
            throw new IllegalArgumentException("recoveryRate must be in [0, 1)");
        }
        for (HazardSegment seg : segments) {
            if (seg.hazardRate() < 0.0 || !Double.isFinite(seg.hazardRate())) {
                throw new IllegalArgumentException("hazardRate must be finite and >= 0");
            }
        }
        this.segments = List.copyOf(segments);
        this.recoveryRate = recoveryRate;
    }

    public static HazardCurve fromSpreadCurve(CreditSpreadCurve spreadCurve, double recoveryRate) {
        double lgd = 1.0 - recoveryRate;
        List<HazardSegment> segs = new ArrayList<>();
        for (CreditSpreadCurve.SpreadNode node : spreadCurve.nodes()) {
            double spreadDecimal = node.spreadBps() / 10_000.0;
            double lambda = Math.max(0.0, spreadDecimal / lgd);
            segs.add(new HazardSegment(node.tenorYears(), lambda));
        }
        return new HazardCurve(segs, recoveryRate);
    }

    public double recoveryRate() {
        return recoveryRate;
    }

    public double lossGivenDefault() {
        return 1.0 - recoveryRate;
    }

    /** Cumulative hazard integral from 0 to tYears. */
    public double cumulativeHazard(double tYears) {
        if (tYears <= 0.0) return 0.0;
        double prevT = 0.0;
        double integral = 0.0;
        for (HazardSegment seg : segments) {
            if (tYears <= seg.endTenorYears()) {
                integral += seg.hazardRate() * (tYears - prevT);
                return integral;
            }
            integral += seg.hazardRate() * (seg.endTenorYears() - prevT);
            prevT = seg.endTenorYears();
        }
        // Flat hazard extrapolation beyond last segment
        HazardSegment last = segments.get(segments.size() - 1);
        integral += last.hazardRate() * (tYears - prevT);
        return integral;
    }

    /** Survival probability S(t) = exp(-H(t)), strictly in [0, 1]. */
    public double survivalProbability(double tYears) {
        double s = Math.exp(-cumulativeHazard(tYears));
        if (s < 0.0 || s > 1.0 || !Double.isFinite(s)) {
            throw new EngineException.InvariantViolationException("Survival probability out of [0,1]: " + s);
        }
        return s;
    }

    /** Cumulative default probability PD(t) = 1 - S(t) in [0, 1]. */
    public double cumulativeDefaultProbability(double tYears) {
        return 1.0 - survivalProbability(tYears);
    }

    /** Marginal default probability over (t1, t2] = S(t1) - S(t2) >= 0. */
    public double marginalDefaultProbability(double t1Years, double t2Years) {
        if (t2Years < t1Years) {
            throw new IllegalArgumentException("t2Years must be >= t1Years");
        }
        double s1 = survivalProbability(t1Years);
        double s2 = survivalProbability(t2Years);
        double m = s1 - s2;
        if (m < -1e-15) {
            throw new EngineException.InvariantViolationException("Survival probability increased with time: " + s1 + " -> " + s2);
        }
        return Math.max(0.0, m);
    }
}
