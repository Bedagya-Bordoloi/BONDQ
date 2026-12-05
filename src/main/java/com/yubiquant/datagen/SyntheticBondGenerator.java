package com.yubiquant.datagen;

import com.yubiquant.engine.calendar.BusinessDayConvention;
import com.yubiquant.engine.calendar.WeekendOnlyCalendar;
import com.yubiquant.engine.daycount.DayCountConvention;
import com.yubiquant.engine.instrument.BondTerms;
import com.yubiquant.engine.instrument.BondType;
import com.yubiquant.engine.validation.ValuationCase;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

/**
 * Seeded, reproducible out-of-sample bonds. Uniform over day counts, frequencies, business-day conventions
 * and the EOM flag; coupons 0% to 12% in 1/8% steps; maturities 6 months to 30 years; issue dates 2015-2026;
 * ~10% zero-coupon, ~10% with stubs, ~5% floaters; yields -1% to 15%. Same seed, same bonds, on any JVM
 * ({@link SplittableRandom} is specified bit-for-bit).
 */
public final class SyntheticBondGenerator {
    public static final long DEFAULT_SEED = 20261206L;
    public static final String NSE = "NSE";

    private static final DayCountConvention[] DCS = DayCountConvention.values();
    private static final int[] FREQS = {1, 2, 4, 12};
    private static final BusinessDayConvention[] BDCS = BusinessDayConvention.values();

    private final SplittableRandom r;
    private final boolean parityMode;
    private int counter;

    public SyntheticBondGenerator(long seed) {
        this(seed, false);
    }

    /**
     * @param parityMode restricts to what the QuantLib reference models identically: fixed and zero-coupon
     *                   bonds, unadjusted accrual, no ex-coupon, weekend-only calendar, periodic yields
     */
    public SyntheticBondGenerator(long seed, boolean parityMode) {
        this.r = new SplittableRandom(seed);
        this.parityMode = parityMode;
    }

    public List<ValuationCase> generate(int n) {
        List<ValuationCase> out = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            out.add(next());
        }
        return out;
    }

    /** n cases of which the last {@code invalid} have a firstCouponDate off the coupon grid (INVALID_SCHEDULE). */
    public List<ValuationCase> generateWithInvalid(int n, int invalid) {
        List<ValuationCase> out = generate(n - invalid);
        for (int i = 0; i < invalid; i++) {
            ValuationCase c = next();
            BondTerms t = c.terms();
            LocalDate offGrid = t.issueDate().plusDays(17);
            BondTerms bad = new BondTerms(t.bondId() + "-offgrid", BondType.FIXED, t.faceValue(), 0.05, 2, t.issueDate(),
                    t.issueDate().plusYears(5).withDayOfMonth(10), t.dayCount(), t.businessDayConvention(), t.calendar(),
                    false, false, offGrid.withDayOfMonth(Math.min(offGrid.getDayOfMonth(), 8) + 1), null, 0, 0.0, null);
            out.add(new ValuationCase(bad, t.issueDate().plusMonths(3), 0.05));
        }
        return out;
    }

    public ValuationCase next() {
        String id = "SYN-" + (++counter);
        double kindDraw = r.nextDouble();
        BondType type = kindDraw < 0.10 ? BondType.ZERO : (!parityMode && kindDraw < 0.15) ? BondType.FLOATING : BondType.FIXED;
        int f = FREQS[r.nextInt(FREQS.length)];
        int m = 12 / f;
        DayCountConvention dc = DCS[r.nextInt(DCS.length)];
        BusinessDayConvention bdc = BDCS[r.nextInt(BDCS.length)];
        boolean eom = r.nextBoolean();
        String cal = parityMode || r.nextBoolean() ? WeekendOnlyCalendar.ID : NSE;
        LocalDate issue = LocalDate.of(2015 + r.nextInt(12), 1 + r.nextInt(12), 1 + r.nextInt(28));
        int months = 6 + r.nextInt(30 * 12 - 6 + 1);
        months = Math.max(m, months - months % m);
        LocalDate maturity = issue.plusMonths(months);
        if (r.nextDouble() < 0.3) {
            maturity = maturity.plusDays(1 + r.nextInt(20)); // off-grid issue: natural short first stub
        }
        if (eom && r.nextBoolean()) {
            maturity = maturity.withDayOfMonth(maturity.lengthOfMonth());
        }
        double coupon = type == BondType.ZERO ? 0.0 : r.nextInt(97) / 800.0;
        LocalDate first = null;
        LocalDate lastRegular = null;
        if (type != BondType.ZERO && r.nextDouble() < 0.10 && months >= 3 * m) {
            if (r.nextBoolean()) {
                boolean eomGrid = eom && maturity.getDayOfMonth() == maturity.lengthOfMonth();
                int k = months / m - 1 - r.nextInt(2);
                LocalDate cand = maturity.minusMonths((long) k * m);
                if (eomGrid) cand = cand.withDayOfMonth(cand.lengthOfMonth());
                if (cand.isAfter(issue) && cand.isBefore(maturity)) first = cand;
            } else {
                int shift = 5 + r.nextInt(40);
                LocalDate base = maturity.minusMonths(m);
                LocalDate cand = r.nextBoolean() ? base.minusDays(shift) : base.plusDays(Math.min(shift, 20));
                if (cand.isAfter(issue.plusMonths(m)) && cand.isBefore(maturity)) lastRegular = cand;
            }
        }
        boolean adjustAccrual = !parityMode && r.nextDouble() < 0.2;
        int exDays = !parityMode && type == BondType.FIXED && r.nextDouble() < 0.05 ? 7 : 0;
        double spread = type == BondType.FLOATING ? r.nextInt(301) / 10000.0 : 0.0;
        Double reset = type == BondType.FLOATING ? r.nextInt(1201) / 10000.0 : null;
        if (type == BondType.FLOATING) coupon = 0.0;
        BondTerms t = new BondTerms(id, type, BigDecimal.valueOf(100), coupon, f, issue, maturity, dc, bdc, cal, eom,
                adjustAccrual, first, lastRegular, exDays, spread, reset);
        long span = ChronoUnit.DAYS.between(issue, maturity);
        LocalDate settle = issue.plusDays(1 + r.nextLong(Math.max(1, span - 8)));
        double y = (-100 + r.nextInt(1601)) / 10000.0;
        return new ValuationCase(t, settle, y);
    }
}
