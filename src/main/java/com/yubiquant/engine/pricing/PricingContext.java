package com.yubiquant.engine.pricing;

import com.yubiquant.engine.cashflow.CashFlow;
import com.yubiquant.engine.cashflow.CashFlowType;
import com.yubiquant.engine.daycount.DayCount;
import com.yubiquant.engine.daycount.ReferencePeriod;
import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.instrument.BondTerms;
import com.yubiquant.engine.validation.Invariants;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

/**
 * Everything that depends on (bond, settlement) but not on the yield: the live flows, their discount
 * times and the accrued interest. Built once, then priced at many yields (solver, risk, shocks).
 *
 * <p>Discount times use the street (stepwise) convention: each flow's time is the previous flow's time
 * plus the day-count fraction of the step, measured with that coupon's reference period. For the first
 * live coupon the step is yf(accrualStart, payment) - yf(accrualStart, settlement); for ACT/ACT ICMA that is
 * exactly (days settlement..next coupon)/(days in coupon period)/f. Non-coupon flows (zero-coupon principal)
 * use the notional one-year reference period [payment - 1y, payment]. This is the QuantLib CashFlows
 * convention, which is what makes parity possible.
 *
 * <p>Ex-coupon: when settlement is on or after paymentDate - exCouponDays, the next coupon belongs to the
 * seller; it is removed from the PV and accrued becomes negative (interest from settlement to accrual end).
 */
public final class PricingContext {
    private final BondTerms terms;
    private final LocalDate settlement;
    private final double[] amounts;
    private final double[] times;
    private final LocalDate[] payDates;
    private final BigDecimal accrued;
    private final boolean exCoupon;
    private final double undiscountedSum;

    private PricingContext(BondTerms terms, LocalDate settlement, double[] amounts, double[] times, LocalDate[] payDates,
                           BigDecimal accrued, boolean exCoupon) {
        this.terms = terms;
        this.settlement = settlement;
        this.amounts = amounts;
        this.times = times;
        this.payDates = payDates;
        this.accrued = accrued;
        this.exCoupon = exCoupon;
        double s = 0;
        for (double a : amounts) {
            s += a;
        }
        this.undiscountedSum = s;
    }

    public static PricingContext build(BondTerms terms, List<CashFlow> flows, LocalDate settlement) {
        if (settlement == null) {
            throw new EngineException.InvalidTermsException("settlementDate is required");
        }
        LocalDate finalPay = flows.get(flows.size() - 1).paymentDate();
        if (!settlement.isBefore(finalPay)) {
            throw new EngineException.InvalidTermsException("settlement " + settlement + " is on or after the final payment " + finalPay);
        }
        DayCount dc = terms.dayCount().impl();
        int f = terms.frequency();
        List<Double> amts = new ArrayList<>();
        List<Double> ts = new ArrayList<>();
        List<LocalDate> dates = new ArrayList<>();
        CashFlow next = null;
        boolean ex = false;
        double t = 0.0;
        LocalDate last = settlement;
        for (CashFlow cf : flows) {
            if (!cf.paymentDate().isAfter(settlement)) {
                continue; // I9: flows on or before settlement are excluded
            }
            boolean thisEx = false;
            if (next == null) {
                next = cf;
                thisEx = terms.exCouponDays() > 0 && cf.type() != CashFlowType.PRINCIPAL
                        && !settlement.isBefore(cf.paymentDate().minusDays(terms.exCouponDays()));
                ex = thisEx;
            }
            t += stepTime(cf, dc, f, settlement, last);
            last = cf.paymentDate();
            double amount = thisEx ? cf.principalAmount() : cf.amount();
            if (amount != 0.0) {
                amts.add(amount);
                ts.add(t);
                dates.add(cf.paymentDate());
            }
        }
        BigDecimal accrued = accrued(terms, next, settlement, ex, dc);
        double[] a = new double[amts.size()];
        double[] tt = new double[ts.size()];
        for (int i = 0; i < a.length; i++) {
            a[i] = amts.get(i);
            tt[i] = Invariants.finite("discount time", ts.get(i));
        }
        LocalDate[] d = dates.toArray(new LocalDate[0]);
        Invariants.checkAfterSettlement(settlement, d);
        if (a.length == 0) {
            throw new EngineException.InvalidTermsException("no cash flows after settlement " + settlement);
        }
        return new PricingContext(terms, settlement, a, tt, d, accrued, ex);
    }

    static double stepTime(CashFlow cf, DayCount dc, int f, LocalDate npvDate, LocalDate last) {
        LocalDate pay = cf.paymentDate();
        if (cf.type() == CashFlowType.PRINCIPAL) {
            LocalDate rs = last.equals(npvDate) ? pay.minusYears(1) : last;
            if (!rs.isBefore(pay)) {
                return 0.0;
            }
            return dc.yearFraction(last, pay, new ReferencePeriod(rs, pay), 1);
        }
        ReferencePeriod ref = cf.referencePeriod();
        if (!last.equals(cf.accrualStart())) {
            return dc.yearFraction(cf.accrualStart(), pay, ref, f) - dc.yearFraction(cf.accrualStart(), last, ref, f);
        }
        return dc.yearFraction(last, pay, ref, f);
    }

    private static BigDecimal accrued(BondTerms terms, CashFlow next, LocalDate settlement, boolean ex, DayCount dc) {
        if (next == null || next.type() == CashFlowType.PRINCIPAL || next.rate() == 0.0) {
            return BigDecimal.ZERO;
        }
        ReferencePeriod ref = next.referencePeriod();
        int f = terms.frequency();
        double yf;
        if (ex) {
            if (!settlement.isBefore(next.accrualEnd())) {
                return BigDecimal.ZERO;
            }
            yf = -dc.yearFraction(settlement, next.accrualEnd(), ref, f);
        } else {
            if (!settlement.isAfter(next.accrualStart())) {
                return BigDecimal.ZERO;
            }
            LocalDate end = settlement.isBefore(next.accrualEnd()) ? settlement : next.accrualEnd();
            yf = dc.yearFraction(next.accrualStart(), end, ref, f);
        }
        return BigDecimal.valueOf(100).multiply(BigDecimal.valueOf(next.rate()), NumericPolicy.MC)
                .multiply(new BigDecimal(Invariants.finite("accrual fraction", yf)), NumericPolicy.MC);
    }

    public BondTerms terms() { return terms; }
    public LocalDate settlement() { return settlement; }
    public int size() { return amounts.length; }
    public double amount(int i) { return amounts[i]; }
    public double time(int i) { return times[i]; }
    public LocalDate payDate(int i) { return payDates[i]; }
    public BigDecimal accrued() { return accrued; }
    public boolean exCoupon() { return exCoupon; }
    public double undiscountedSum() { return undiscountedSum; }
    public double maturityTime() { return times[times.length - 1]; }
}
