package com.yubiquant.engine.curve;

import com.yubiquant.engine.EngineInfo;
import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.pricing.Compounding;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Immutable, content-addressed curve. The checksum is SHA-256 over canonical JSON (sorted keys, rates at
 * fixed 12 dp, no whitespace) and the versionId is derived from it, so uploading identical content
 * always yields the same versionId.
 *
 * <p>Hard errors (I11: duplicate or descending tenors, non-positive tenor, non-finite rate, empty curve,
 * compounding other than CONTINUOUS) raise INVALID_TERMS. Soft sanity failures (a zero rate outside
 * [-5%, 50%], or discount factors increasing in t although every rate is non-negative, i.e. negative
 * forwards) produce a REJECTED snapshot, which can be stored and inspected but never priced against (I13).
 */
public record CurveSnapshot(String versionId, LocalDate asOf, String source, List<CurvePoint> points,
                            Compounding compounding, String checksum, CurveStatus status, String statusReason) {

    public static final double MIN_RATE = -0.05;
    public static final double MAX_RATE = 0.50;

    public CurveSnapshot {
        points = List.copyOf(points);
    }

    public static CurveSnapshot create(LocalDate asOf, String source, List<CurvePoint> points, Compounding compounding) {
        if (asOf == null) throw new EngineException.InvalidTermsException("curve asOf is required");
        if (points == null || points.isEmpty()) throw new EngineException.InvalidTermsException("curve has no points");
        Compounding comp = compounding == null ? Compounding.CONTINUOUS : compounding;
        if (comp != Compounding.CONTINUOUS) {
            throw new EngineException.InvalidTermsException("curve snapshots must be CONTINUOUS; got " + comp);
        }
        String src = source == null ? "" : source;
        for (int i = 0; i < points.size(); i++) {
            CurvePoint p = points.get(i);
            if (p == null || p.tenorDays() <= 0) throw new EngineException.InvalidTermsException("curve tenor must be positive at index " + i);
            if (!Double.isFinite(p.zeroRate())) throw new EngineException.InvalidTermsException("non-finite zero rate at index " + i);
            if (i > 0 && p.tenorDays() <= points.get(i - 1).tenorDays()) {
                throw new EngineException.InvalidTermsException("curve tenors must be unique and ascending (I11); index " + i
                        + " has " + p.tenorDays() + " after " + points.get(i - 1).tenorDays());
            }
        }
        String canonical = canonicalJson(asOf, src, points, comp);
        String checksum = EngineInfo.sha256Hex(canonical);
        String reason = sanityFailure(points);
        return new CurveSnapshot("cv-" + checksum.substring(0, 20), asOf, src, points, comp, checksum,
                reason == null ? CurveStatus.ACTIVE : CurveStatus.REJECTED, reason == null ? "" : reason);
    }

    static String sanityFailure(List<CurvePoint> pts) {
        boolean allNonNegative = true;
        for (CurvePoint p : pts) {
            if (p.zeroRate() < MIN_RATE || p.zeroRate() > MAX_RATE) {
                return "zero rate " + p.zeroRate() + " at " + p.tenorDays() + "d outside [" + MIN_RATE + ", " + MAX_RATE + "]";
            }
            allNonNegative &= p.zeroRate() >= 0;
        }
        if (allNonNegative) {
            double prevDf = 1.0;
            for (CurvePoint p : pts) {
                double df = Math.exp(-p.zeroRate() * p.timeYears());
                if (df > prevDf) {
                    return "discount factor increases at " + p.tenorDays() + "d although all rates are non-negative (I11)";
                }
                prevDf = df;
            }
        }
        return null;
    }

    public static String canonicalJson(LocalDate asOf, String source, List<CurvePoint> points, Compounding comp) {
        StringBuilder sb = new StringBuilder();
        sb.append("{\"asOf\":\"").append(asOf).append("\",\"compounding\":\"").append(comp).append("\",\"points\":[");
        List<String> rendered = new ArrayList<>();
        for (CurvePoint p : points) {
            rendered.add("{\"tenorDays\":" + p.tenorDays() + ",\"zeroRate\":"
                    + new BigDecimal(p.zeroRate()).setScale(12, RoundingMode.HALF_EVEN).toPlainString() + "}");
        }
        sb.append(String.join(",", rendered)).append("],\"source\":\"").append(escape(source)).append("\"}");
        return sb.toString();
    }

    private static String escape(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    /** I13: only ACTIVE snapshots may be priced against. */
    public void requireActive() {
        if (status != CurveStatus.ACTIVE) {
            throw new EngineException.StaleSnapshotException("curve " + versionId + " is " + status + ": " + statusReason);
        }
    }
}
