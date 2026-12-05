package com.yubiquant.engine.risk;

import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.pricing.Compounding;
import com.yubiquant.engine.pricing.PriceFromYield;
import com.yubiquant.engine.pricing.PricingContext;
import com.yubiquant.engine.trace.CalculationTrace;
import com.yubiquant.engine.validation.Invariants;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/**
 * Analytic risk from the same discount times used for pricing (t in years):
 * Macaulay = sum t PV / P; Modified = Macaulay / (1 + y/n) (= Macaulay for continuous);
 * Convexity = (1/P) sum t (t + 1/n) PV / (1 + y/n)^2 (t^2 for continuous);
 * DV01 = Modified * P * 1e-4. Modified * P equals -dP/dy exactly, so DV01 is cross-checked against the
 * central difference (P(y-1bp) - P(y+1bp)) / 2 (invariant I7, tolerance 1e-6 per 100 face).
 */
public final class RiskCalculator {
    public static final double BP = 1e-4;
    public static final double DV01_FD_TOLERANCE = 1e-6;

    private RiskCalculator() {}

    public static RiskBundle compute(PricingContext c, double y, Compounding comp, BigDecimal notional, CalculationTrace trace) {
        int f = c.terms().frequency();
        double p = PriceFromYield.dirty(c, y, comp);
        if (!(p > 0)) {
            throw new EngineException.InvalidTermsException("risk undefined for non-positive price " + p);
        }
        double sumTpv = 0.0;
        for (int i = 0; i < c.size(); i++) {
            double t = c.time(i);
            sumTpv += t * c.amount(i) * comp.discountFactor(y, t, f);
        }
        double mac = sumTpv / p;
        int n = comp.periodsPerYear(f);
        double mod = n == 0 ? mac : mac / (1.0 + y / n);
        double convexity = PriceFromYield.secondDerivative(c, y, comp) / p;
        double dv01 = mod * p * BP;
        double fd = (PriceFromYield.dirty(c, y - BP, comp) - PriceFromYield.dirty(c, y + BP, comp)) / 2.0;
        double scale = notional == null ? 1.0 : notional.doubleValue() / 100.0;
        List<ShockScenario> shocks = new ArrayList<>();
        for (int bp : ShockTable.DEFAULT_SHOCKS_BP) {
            double dy = bp * BP;
            double full = PriceFromYield.dirty(c, y + dy, comp);
            double est = p * (1.0 - mod * dy + 0.5 * convexity * dy * dy);
            shocks.add(new ShockScenario(bp, Invariants.finite("shock price", full), est, full - est));
        }
        RiskBundle r = new RiskBundle(y, p, Invariants.finite("macaulay", mac), Invariants.finite("modified", mod),
                Invariants.finite("convexity", convexity), Invariants.finite("dv01", dv01), dv01 * scale,
                Invariants.finite("fd dv01", fd), -mod * y, new ShockTable(shocks));
        CalculationTrace.add(trace, "risk", "mac=" + mac + " mod=" + mod + " convexity=" + convexity + " dv01=" + dv01 + " fd=" + fd);
        return r;
    }
}
