package com.yubiquant.engine.instrument;

import com.yubiquant.engine.calendar.BusinessDayConvention;
import com.yubiquant.engine.calendar.WeekendOnlyCalendar;
import com.yubiquant.engine.daycount.DayCountConvention;
import com.yubiquant.engine.error.EngineException;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.Set;

/**
 * Term sheet. Rates are decimals (0.05 = 5%). Coupons are paid {@code frequency} times a year.
 * The compact constructor only applies defaults (never throws), so the record can be deserialised;
 * {@link #validate()} enforces every rule and is called by {@link Bond#of}.
 *
 * @param adjustAccrual   when true accrual dates are business-day adjusted too; payment dates always are
 * @param firstCouponDate optional; creates a short or long first stub. Must lie on the regular grid
 *                        generated backwards from {@code lastRegularDate} (or maturity)
 * @param lastRegularDate optional; creates a short or long last stub [lastRegularDate, maturity]
 * @param exCouponDays    calendar days before a payment date from which the next coupon goes to the seller
 * @param lastResetRate   floaters only: the fixing of the current period
 */
public record BondTerms(
        String bondId,
        BondType type,
        BigDecimal faceValue,
        double couponRate,
        int frequency,
        LocalDate issueDate,
        LocalDate maturityDate,
        DayCountConvention dayCount,
        BusinessDayConvention businessDayConvention,
        String calendar,
        boolean eomRule,
        boolean adjustAccrual,
        LocalDate firstCouponDate,
        LocalDate lastRegularDate,
        int exCouponDays,
        double floatingSpread,
        Double lastResetRate) {

    public static final BigDecimal DEFAULT_FACE = BigDecimal.valueOf(100);
    private static final Set<Integer> FREQUENCIES = Set.of(1, 2, 4, 12);
    private static final long MAX_TENOR_YEARS = 120;

    public BondTerms {
        bondId = bondId == null ? "" : bondId;
        faceValue = faceValue == null ? DEFAULT_FACE : faceValue;
        businessDayConvention = businessDayConvention == null ? BusinessDayConvention.UNADJUSTED : businessDayConvention;
        calendar = calendar == null || calendar.isBlank() ? WeekendOnlyCalendar.ID : calendar;
    }

    /** Convenience factory for plain fixed-rate bonds. */
    public static BondTerms fixed(String id, double coupon, int frequency, LocalDate issue, LocalDate maturity, DayCountConvention dc) {
        return new BondTerms(id, BondType.FIXED, DEFAULT_FACE, coupon, frequency, issue, maturity, dc,
                BusinessDayConvention.UNADJUSTED, WeekendOnlyCalendar.ID, false, false, null, null, 0, 0.0, null);
    }

    public BondTerms withCoupon(double c) {
        return new BondTerms(bondId, type, faceValue, c, frequency, issueDate, maturityDate, dayCount, businessDayConvention,
                calendar, eomRule, adjustAccrual, firstCouponDate, lastRegularDate, exCouponDays, floatingSpread, lastResetRate);
    }

    public void validate() {
        if (type == null) throw invalid("type is required");
        if (dayCount == null) throw invalid("dayCount is required");
        if (issueDate == null || maturityDate == null) throw invalid("issueDate and maturityDate are required");
        if (!maturityDate.isAfter(issueDate)) throw invalid("maturityDate must be after issueDate");
        if (ChronoUnit.YEARS.between(issueDate, maturityDate) > MAX_TENOR_YEARS) throw invalid("tenor exceeds " + MAX_TENOR_YEARS + " years");
        if (!FREQUENCIES.contains(frequency)) throw invalid("frequency must be one of 1, 2, 4, 12; got " + frequency);
        if (!Double.isFinite(couponRate) || couponRate < 0 || couponRate > 1) throw invalid("couponRate must be in [0, 1]; got " + couponRate);
        if (faceValue.signum() <= 0) throw invalid("faceValue must be positive");
        if (exCouponDays < 0 || exCouponDays > 31) throw invalid("exCouponDays must be in [0, 31]");
        if (!Double.isFinite(floatingSpread)) throw invalid("floatingSpread must be finite");
        switch (type) {
            case ZERO -> {
                if (couponRate != 0.0) throw invalid("zero-coupon bond must have couponRate 0");
                if (firstCouponDate != null || lastRegularDate != null) throw invalid("zero-coupon bond cannot have stub dates");
            }
            case FLOATING -> {
                if (lastResetRate == null || !Double.isFinite(lastResetRate)) throw invalid("floating bond requires a finite lastResetRate");
            }
            case FIXED -> { }
        }
        if (firstCouponDate != null && (!firstCouponDate.isAfter(issueDate) || firstCouponDate.isAfter(maturityDate))) {
            throw new EngineException.InvalidScheduleException("firstCouponDate must be in (issueDate, maturityDate]");
        }
        if (lastRegularDate != null) {
            if (!lastRegularDate.isAfter(issueDate) || !lastRegularDate.isBefore(maturityDate)) {
                throw new EngineException.InvalidScheduleException("lastRegularDate must be in (issueDate, maturityDate)");
            }
            if (firstCouponDate != null && firstCouponDate.isAfter(lastRegularDate)) {
                throw new EngineException.InvalidScheduleException("firstCouponDate must not be after lastRegularDate");
            }
        }
    }

    private static EngineException invalid(String msg) {
        return new EngineException.InvalidTermsException(msg);
    }
}
