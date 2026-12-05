package com.yubiquant.engine.pricing;

import com.yubiquant.engine.calendar.HolidayCalendar;
import com.yubiquant.engine.cashflow.CashFlowGenerator;
import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.instrument.Bond;
import com.yubiquant.engine.instrument.BondTerms;
import com.yubiquant.engine.instrument.BondType;

import java.time.LocalDate;

/**
 * Coupon that makes a fixed-rate bond's clean price exactly 100 at yield y. Clean price is affine in the
 * coupon rate (both PV and accrued are linear in it), so c = (100 - clean(0)) / (clean(1) - clean(0)).
 */
public final class ParCoupon {
    private ParCoupon() {}

    public static double solve(BondTerms template, HolidayCalendar cal, LocalDate settlement, double y, Compounding comp) {
        if (template.type() != BondType.FIXED) {
            throw new EngineException.InvalidTermsException("par coupon needs a FIXED template bond");
        }
        double c0 = clean(template.withCoupon(0.0), cal, settlement, y, comp);
        double c1 = clean(template.withCoupon(1.0), cal, settlement, y, comp);
        double slope = c1 - c0;
        if (!(slope > 0)) {
            throw new EngineException.InvalidTermsException("degenerate template bond: coupon has no price sensitivity");
        }
        return (100.0 - c0) / slope;
    }

    private static double clean(BondTerms t, HolidayCalendar cal, LocalDate settlement, double y, Compounding comp) {
        Bond b = Bond.of(t);
        PricingContext ctx = PricingContext.build(t, CashFlowGenerator.generate(b, cal), settlement);
        return PriceFromYield.dirty(ctx, y, comp) - ctx.accrued().doubleValue();
    }
}
