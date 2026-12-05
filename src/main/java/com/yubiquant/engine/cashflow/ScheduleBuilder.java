package com.yubiquant.engine.cashflow;

import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.instrument.BondTerms;
import com.yubiquant.engine.instrument.BondType;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Generates unadjusted accrual periods backwards from maturity (or from lastRegularDate when a last stub
 * is requested). Grid dates are computed from the anchor as anchor - k*tenor (never cumulatively, so a
 * 31st does not drift to the 28th). With eomRule and a month-end anchor every grid date is moved to its
 * month end.
 * <p>Stubs: without firstCouponDate the period [issue, first grid date] is a short first stub when issue is
 * off-grid. With firstCouponDate (which must be on the grid) [issue, firstCouponDate] is a short or long
 * first stub. With lastRegularDate, [lastRegularDate, maturity] is a short or long last stub.
 * Stub reference periods are the notional regular periods ending at the first coupon / starting at the last
 * regular date (end - tenor, start + tenor), as in the ICMA rule book and QuantLib.
 */
public final class ScheduleBuilder {
    private static final int MAX_PERIODS = 12 * 130;

    private ScheduleBuilder() {}

    public static List<SchedulePeriod> build(BondTerms t) {
        if (t.type() == BondType.ZERO) {
            return List.of(new SchedulePeriod(t.issueDate(), t.maturityDate(), t.issueDate(), t.maturityDate(), StubRule.REGULAR));
        }
        int m = 12 / t.frequency();
        LocalDate issue = t.issueDate();
        LocalDate maturity = t.maturityDate();
        LocalDate first = t.firstCouponDate();
        LocalDate lastRegular = t.lastRegularDate();
        LocalDate anchor = lastRegular != null ? lastRegular : maturity;
        LocalDate start = first != null ? first : issue;
        boolean eom = t.eomRule() && isMonthEnd(anchor);

        List<LocalDate> grid = new ArrayList<>();
        int k = 0;
        LocalDate d = anchor;
        while (d.isAfter(start)) {
            grid.add(d);
            if (++k > MAX_PERIODS) {
                throw new EngineException.InvalidScheduleException("too many coupon periods");
            }
            d = step(anchor, k * m, eom);
        }
        // d is now the first grid date on or before start; it sits at grid index k
        if (first != null && !d.equals(first)) {
            throw new EngineException.InvalidScheduleException("firstCouponDate " + first
                    + " is not on the regular coupon grid generated backwards from " + anchor);
        }
        Collections.reverse(grid);
        List<LocalDate> b = new ArrayList<>(grid.size() + 3);
        b.add(issue);
        if (first != null) {
            b.add(first);
        }
        b.addAll(grid);
        if (lastRegular != null) {
            b.add(maturity);
        }
        LocalDate naturalFirstStart = first != null ? step(anchor, (k + 1) * m, eom) : d;

        List<SchedulePeriod> out = new ArrayList<>(b.size() - 1);
        int n = b.size() - 1;
        for (int i = 0; i < n; i++) {
            LocalDate s = b.get(i);
            LocalDate e = b.get(i + 1);
            if (!s.isBefore(e)) {
                throw new EngineException.InvalidScheduleException("non-increasing schedule dates " + s + " .. " + e);
            }
            boolean isLastStub = lastRegular != null && i == n - 1;
            if (isLastStub) {
                LocalDate naturalEnd = eom ? monthEnd(s.plusMonths(m)) : s.plusMonths(m);
                if (e.equals(naturalEnd)) {
                    out.add(new SchedulePeriod(s, e, s, e, StubRule.REGULAR));
                } else {
                    out.add(new SchedulePeriod(s, e, s, s.plusMonths(m), e.isBefore(naturalEnd) ? StubRule.SHORT_LAST : StubRule.LONG_LAST));
                }
            } else if (i == 0) {
                if (s.equals(naturalFirstStart)) {
                    out.add(new SchedulePeriod(s, e, s, e, StubRule.REGULAR));
                } else {
                    out.add(new SchedulePeriod(s, e, e.minusMonths(m), e, s.isAfter(naturalFirstStart) ? StubRule.SHORT_FIRST : StubRule.LONG_FIRST));
                }
            } else {
                out.add(new SchedulePeriod(s, e, s, e, StubRule.REGULAR));
            }
        }
        return List.copyOf(out);
    }

    static LocalDate step(LocalDate anchor, int monthsBack, boolean eom) {
        LocalDate d = anchor.minusMonths(monthsBack);
        return eom ? monthEnd(d) : d;
    }

    static boolean isMonthEnd(LocalDate d) {
        return d.getDayOfMonth() == d.lengthOfMonth();
    }

    static LocalDate monthEnd(LocalDate d) {
        return d.withDayOfMonth(d.lengthOfMonth());
    }
}
