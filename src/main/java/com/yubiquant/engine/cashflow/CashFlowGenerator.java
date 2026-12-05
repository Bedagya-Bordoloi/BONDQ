package com.yubiquant.engine.cashflow;

import com.yubiquant.engine.calendar.BusinessDayConvention;
import com.yubiquant.engine.calendar.HolidayCalendar;
import com.yubiquant.engine.daycount.DayCount;
import com.yubiquant.engine.daycount.ReferencePeriod;
import com.yubiquant.engine.instrument.Bond;
import com.yubiquant.engine.instrument.BondTerms;
import com.yubiquant.engine.instrument.FixedRateBond;
import com.yubiquant.engine.instrument.FloatingRateBond;
import com.yubiquant.engine.instrument.ZeroCouponBond;
import com.yubiquant.engine.validation.Invariants;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Turns a schedule into cash flows per 100 face. Payment dates are always adjusted with the bond's
 * business-day convention; accrual dates (and the reference periods derived from them) only when
 * {@code adjustAccrual} is set. Principal is paid once, merged with the final coupon.
 */
public final class CashFlowGenerator {
    private static final double FACE = 100.0;

    private CashFlowGenerator() {}

    /** Fixed and zero bonds; floaters are projected flat at their last reset rate. */
    public static List<CashFlow> generate(Bond bond, HolidayCalendar cal) {
        Double reset = bond.terms().lastResetRate();
        return generate(bond, cal, RateProjector.flat(reset == null ? 0.0 : reset));
    }

    public static List<CashFlow> generate(Bond bond, HolidayCalendar cal, RateProjector projector) {
        BondTerms t = bond.terms();
        DayCount dc = t.dayCount().impl();
        BusinessDayConvention bdc = t.businessDayConvention();
        List<SchedulePeriod> periods = ScheduleBuilder.build(t);
        List<CashFlow> out = new ArrayList<>(periods.size());
        int n = periods.size();
        for (int i = 0; i < n; i++) {
            SchedulePeriod p = periods.get(i);
            boolean last = i == n - 1;
            LocalDate as = t.adjustAccrual() ? bdc.adjust(p.start(), cal) : p.start();
            LocalDate ae = t.adjustAccrual() ? bdc.adjust(p.end(), cal) : p.end();
            LocalDate rs = t.adjustAccrual() ? bdc.adjust(p.refStart(), cal) : p.refStart();
            LocalDate re = t.adjustAccrual() ? bdc.adjust(p.refEnd(), cal) : p.refEnd();
            LocalDate pay = bdc.adjust(p.end(), cal);
            if (t.adjustAccrual() && !as.isBefore(ae) && n > 1) {
                // A stub of a day or two can collapse when both ends roll to the same business day. Like QuantLib's
                // schedule (duplicate adjusted dates are dropped) we remove the empty period: a collapsed first stub
                // disappears (the next period starts on the same adjusted date); a collapsed last stub hands the
                // principal to the previous flow.
                if (i == 0) {
                    continue;
                }
                if (last) {
                    CashFlow prev = out.remove(out.size() - 1);
                    out.add(new CashFlow(prev.accrualStart(), prev.accrualEnd(), prev.paymentDate(), prev.yearFraction(), prev.rate(),
                            prev.couponAmount(), FACE, CashFlowType.COUPON_AND_PRINCIPAL, prev.stub(), prev.stubRule(),
                            prev.referenceStart(), prev.referenceEnd()));
                    continue;
                }
            }
            CashFlow cf = switch (bond) {
                case ZeroCouponBond z -> {
                    double yf = dc.yearFraction(as, ae, new ReferencePeriod(rs, re), 0);
                    yield new CashFlow(as, ae, pay, yf, 0.0, 0.0, FACE, CashFlowType.PRINCIPAL, false, StubRule.REGULAR, rs, re);
                }
                case FixedRateBond f -> {
                    double yf = dc.yearFraction(as, ae, new ReferencePeriod(rs, re), t.frequency());
                    yield coupon(as, ae, pay, yf, t.couponRate(), last, p.stubRule(), rs, re);
                }
                case FloatingRateBond fl -> {
                    double yf = dc.yearFraction(as, ae, new ReferencePeriod(rs, re), t.frequency());
                    double rate = projector.indexRate(p, as, ae, yf) + t.floatingSpread();
                    yield coupon(as, ae, pay, yf, rate, last, p.stubRule(), rs, re);
                }
            };
            out.add(cf);
        }
        Invariants.checkSchedule(out);
        return List.copyOf(out);
    }

    private static CashFlow coupon(LocalDate as, LocalDate ae, LocalDate pay, double yf, double rate, boolean last,
                                   StubRule stub, LocalDate rs, LocalDate re) {
        double coupon = FACE * rate * yf;
        return new CashFlow(as, ae, pay, yf, rate, coupon, last ? FACE : 0.0,
                last ? CashFlowType.COUPON_AND_PRINCIPAL : CashFlowType.COUPON, stub.isStub(), stub, rs, re);
    }
}
