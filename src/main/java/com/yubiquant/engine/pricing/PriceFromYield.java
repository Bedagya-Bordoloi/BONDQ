package com.yubiquant.engine.pricing;

import com.yubiquant.engine.trace.CalculationTrace;
import com.yubiquant.engine.validation.Invariants;

import java.math.BigDecimal;

/**
 * Dirty = sum CF_k * DF(y, t_k). The discounting loop is double precision and runs in a fixed order
 * (no parallel streams), so results are bit-for-bit reproducible. Accrued is BigDecimal (DECIMAL128);
 * the final price is assembled in BigDecimal and rounded once:
 * dirty8 = round(dirty), accrued8 = round(accrued), clean8 = dirty8 - accrued8 (so I1 holds exactly).
 */
public final class PriceFromYield {
    private PriceFromYield() {}

    public static double dirty(PricingContext c, double y, Compounding comp) {
        int f = c.terms().frequency();
        double sum = 0.0;
        for (int i = 0; i < c.size(); i++) {
            sum += c.amount(i) * comp.discountFactor(y, c.time(i), f);
        }
        return sum;
    }

    /** dP/dy (analytic). */
    public static double derivative(PricingContext c, double y, Compounding comp) {
        int f = c.terms().frequency();
        double sum = 0.0;
        for (int i = 0; i < c.size(); i++) {
            double t = c.time(i);
            sum += c.amount(i) * comp.discountFactor(y, t, f) * comp.logDerivative(y, t, f);
        }
        return sum;
    }

    /** d2P/dy2 (analytic). */
    public static double secondDerivative(PricingContext c, double y, Compounding comp) {
        int f = c.terms().frequency();
        double sum = 0.0;
        for (int i = 0; i < c.size(); i++) {
            double t = c.time(i);
            sum += c.amount(i) * comp.discountFactor(y, t, f) * comp.logSecondDerivative(y, t, f);
        }
        return sum;
    }

    public static PriceResult price(PricingContext c, double y, Compounding comp, CalculationTrace trace) {
        Invariants.finite("yield", y);
        double dirty = Invariants.finite("dirty price", dirty(c, y, comp));
        BigDecimal dirty8 = NumericPolicy.round(dirty, NumericPolicy.PRICE_SCALE);
        BigDecimal accrued8 = NumericPolicy.round(c.accrued(), NumericPolicy.ACCRUED_SCALE);
        BigDecimal clean8 = dirty8.subtract(accrued8);
        Invariants.checkPrice(dirty8, clean8, accrued8);
        CalculationTrace.add(trace, "discount", "flows=" + c.size() + " y=" + y + " compounding=" + comp
                + " tLast=" + c.maturityTime() + " dirtyRaw=" + dirty);
        CalculationTrace.add(trace, "accrued", "accrued=" + c.accrued().toPlainString() + " exCoupon=" + c.exCoupon());
        CalculationTrace.add(trace, "assemble", "dirty=" + dirty8 + " clean=" + clean8 + " accrued=" + accrued8);
        return new PriceResult(dirty8, clean8, accrued8, dirty);
    }
}
