package com.yubiquant.engine.risk;

import com.yubiquant.engine.curve.CurvePoint;
import com.yubiquant.engine.curve.CurveSnapshot;
import com.yubiquant.engine.curve.CurveStatus;
import com.yubiquant.engine.curve.DiscountCurve;
import com.yubiquant.engine.curve.InterpolationMethod;
import com.yubiquant.engine.pricing.CurvePricer;
import com.yubiquant.engine.pricing.NumericPolicy;
import com.yubiquant.engine.pricing.PricingContext;
import com.yubiquant.engine.trace.CalculationTrace;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Computes Key-Rate Durations (KRD) by bumping individual curve pillars (e.g. 1Y, 2Y, 5Y, 10Y, 20Y, 30Y)
 * by +/- 1 bp and repricing off the perturbed discount curve.
 */
public final class KeyRateDurationCalculator {

    private static final double BUMP_BP = 0.0001; // 1 bp

    private KeyRateDurationCalculator() {}

    public static Map<Integer, BigDecimal> keyRateDurations(
            PricingContext ctx,
            DiscountCurve baseCurve,
            InterpolationMethod method,
            boolean allowExtrapolation) {

        double baseDirty = CurvePricer.price(ctx, baseCurve, null, new CalculationTrace()).price().dirtyUnrounded();
        if (baseDirty <= 0.0) {
            return Map.of();
        }

        List<CurvePoint> pts = baseCurve.snapshot().points();
        Map<Integer, BigDecimal> krds = new LinkedHashMap<>();
        for (int idx = 0; idx < pts.size(); idx++) {
            int tenorDays = pts.get(idx).tenorDays();
            DiscountCurve up = bumpPillar(baseCurve.snapshot(), idx, +BUMP_BP, method, allowExtrapolation);
            DiscountCurve dn = bumpPillar(baseCurve.snapshot(), idx, -BUMP_BP, method, allowExtrapolation);
            double pUp = CurvePricer.price(ctx, up, null, new CalculationTrace()).price().dirtyUnrounded();
            double pDn = CurvePricer.price(ctx, dn, null, new CalculationTrace()).price().dirtyUnrounded();
            double krd = (pDn - pUp) / (2.0 * BUMP_BP * baseDirty);
            krds.put(tenorDays, NumericPolicy.round(krd, NumericPolicy.RISK_SCALE));
        }
        return krds;
    }

    private static DiscountCurve bumpPillar(
            CurveSnapshot snap,
            int targetIdx,
            double deltaRate,
            InterpolationMethod method,
            boolean allowExtrapolation) {
        List<CurvePoint> bumped = new ArrayList<>(snap.points().size());
        for (int i = 0; i < snap.points().size(); i++) {
            CurvePoint p = snap.points().get(i);
            double r = (i == targetIdx) ? p.zeroRate() + deltaRate : p.zeroRate();
            bumped.add(new CurvePoint(p.tenorDays(), r));
        }
        CurveSnapshot bumpedSnap = new CurveSnapshot(
                snap.versionId() + "-krd-" + targetIdx,
                snap.asOf(),
                snap.source(),
                bumped,
                snap.compounding(),
                snap.checksum() + "-krd-" + targetIdx,
                CurveStatus.ACTIVE,
                "KRD bump"
        );
        return new DiscountCurve(bumpedSnap, method, allowExtrapolation);
    }
}
