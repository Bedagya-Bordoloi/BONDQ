package com.yubiquant.engine.cashflow;

import com.yubiquant.TestSupport;
import com.yubiquant.engine.calendar.BusinessDayConvention;
import com.yubiquant.engine.daycount.DayCountConvention;
import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.error.ErrorCode;
import com.yubiquant.engine.instrument.Bond;
import com.yubiquant.engine.instrument.BondTerms;
import com.yubiquant.engine.instrument.BondType;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ScheduleBuilderTest {
    private static LocalDate d(String s) {
        return LocalDate.parse(s);
    }

    private static BondTerms terms(String issue, String maturity, int f, boolean eom, String first, String lastReg) {
        return new BondTerms("T", BondType.FIXED, BigDecimal.valueOf(100), 0.06, f, d(issue), d(maturity), DayCountConvention.ACT_ACT_ICMA,
                BusinessDayConvention.UNADJUSTED, "WEEKEND", eom, false, first == null ? null : d(first), lastReg == null ? null : d(lastReg),
                0, 0.0, null);
    }

    private static List<CashFlow> flows(BondTerms t) {
        return CashFlowGenerator.generate(Bond.of(t), TestSupport.CALENDARS.get(t.calendar()));
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 2, 4, 12})
    void regularScheduleHasExpectedCountAndPrincipalOnce(int f) {
        List<CashFlow> cf = flows(terms("2024-01-15", "2029-01-15", f, false, null, null));
        assertThat(cf).hasSize(5 * f);
        assertThat(cf).allMatch(c -> c.stubRule() == StubRule.REGULAR);
        assertThat(cf.stream().filter(c -> c.principalAmount() != 0)).hasSize(1);
        assertThat(cf.get(cf.size() - 1).type()).isEqualTo(CashFlowType.COUPON_AND_PRINCIPAL);
        assertThat(cf.get(0).couponAmount()).isEqualTo(6.0 / f);
    }

    @Test
    void maturityOn31st_withoutEom_keepsDayFromAnchor() {
        List<CashFlow> cf = flows(terms("2024-01-31", "2026-07-31", 4, false, null, null));
        assertThat(cf).extracting(CashFlow::accrualEnd).contains(d("2024-04-30"), d("2024-07-31"), d("2024-10-31"), d("2025-01-31"));
    }

    @Test
    void eomRule_movesGridToMonthEnd() {
        // anchor Feb 28 (month end in a non-leap year): with EOM the August dates are the 31st
        List<CashFlow> on = flows(terms("2024-08-31", "2027-02-28", 2, true, null, null));
        assertThat(on).extracting(CashFlow::accrualEnd)
                .containsExactly(d("2025-02-28"), d("2025-08-31"), d("2026-02-28"), d("2026-08-31"), d("2027-02-28"));
        assertThat(on.get(0).stubRule()).isEqualTo(StubRule.REGULAR);
        // without EOM the grid is anchor - k*6M: Aug 28, so the 2024-08-31 issue is off-grid (short first stub)
        List<CashFlow> off = flows(terms("2024-08-31", "2027-02-28", 2, false, null, null));
        assertThat(off).extracting(CashFlow::accrualEnd)
                .containsExactly(d("2025-02-28"), d("2025-08-28"), d("2026-02-28"), d("2026-08-28"), d("2027-02-28"));
        assertThat(off.get(0).stubRule()).isEqualTo(StubRule.SHORT_FIRST);
    }

    @Test
    void feb29IssueAnnual() {
        List<CashFlow> cf = flows(terms("2024-02-29", "2028-02-29", 1, false, null, null));
        assertThat(cf).extracting(CashFlow::accrualEnd).containsExactly(d("2025-02-28"), d("2026-02-28"), d("2027-02-28"), d("2028-02-29"));
        assertThat(cf.get(0).stubRule()).isEqualTo(StubRule.REGULAR);
    }

    @Test
    void offGridIssue_producesShortFirstStub() {
        List<CashFlow> cf = flows(terms("2024-03-01", "2029-01-15", 2, false, null, null));
        assertThat(cf.get(0).stubRule()).isEqualTo(StubRule.SHORT_FIRST);
        assertThat(cf.get(0).accrualEnd()).isEqualTo(d("2024-07-15"));
        assertThat(cf.get(0).referenceStart()).isEqualTo(d("2024-01-15"));
        assertThat(cf.get(0).yearFraction()).isLessThan(0.5);
    }

    @Test
    void firstCouponDate_longFirstStub() {
        List<CashFlow> cf = flows(terms("2023-11-01", "2029-01-15", 2, false, "2024-07-15", null));
        assertThat(cf.get(0).stubRule()).isEqualTo(StubRule.LONG_FIRST);
        assertThat(cf.get(0).accrualEnd()).isEqualTo(d("2024-07-15"));
        assertThat(cf.get(0).yearFraction()).isGreaterThan(0.5);
    }

    @Test
    void firstCouponDate_shortFirstStub() {
        List<CashFlow> cf = flows(terms("2024-03-01", "2029-01-15", 2, false, "2024-07-15", null));
        assertThat(cf.get(0).stubRule()).isEqualTo(StubRule.SHORT_FIRST);
    }

    @Test
    void lastRegularDate_shortAndLongLastStub() {
        List<CashFlow> shortLast = flows(terms("2024-01-15", "2029-03-01", 2, false, null, "2029-01-15"));
        assertThat(shortLast.get(shortLast.size() - 1).stubRule()).isEqualTo(StubRule.SHORT_LAST);
        List<CashFlow> longLast = flows(terms("2024-01-15", "2029-03-01", 2, false, null, "2028-07-15"));
        assertThat(longLast.get(longLast.size() - 1).stubRule()).isEqualTo(StubRule.LONG_LAST);
        assertThat(longLast.get(longLast.size() - 1).yearFraction()).isGreaterThan(0.5);
    }

    @Test
    void firstCouponOffGrid_isInvalidSchedule() {
        assertThatThrownBy(() -> flows(terms("2024-01-15", "2029-01-15", 2, false, "2024-09-01", null)))
                .isInstanceOf(EngineException.class).extracting(e -> ((EngineException) e).code()).isEqualTo(ErrorCode.INVALID_SCHEDULE);
    }

    @Test
    void zeroCoupon_isSinglePrincipalFlow() {
        BondTerms z = new BondTerms("Z", BondType.ZERO, null, 0.0, 2, d("2024-01-15"), d("2034-01-15"), DayCountConvention.ACT_365F,
                null, null, false, false, null, null, 0, 0.0, null);
        List<CashFlow> cf = flows(z);
        assertThat(cf).hasSize(1);
        assertThat(cf.get(0).type()).isEqualTo(CashFlowType.PRINCIPAL);
        assertThat(cf.get(0).amount()).isEqualTo(100.0);
    }

    @Test
    void paymentDatesAdjusted_accrualOnlyWhenRequested() {
        BondTerms t = new BondTerms("A", BondType.FIXED, null, 0.05, 2, d("2024-01-15"), d("2028-01-15"), DayCountConvention.THIRTY_360_US,
                BusinessDayConvention.FOLLOWING, "WEEKEND", false, false, null, null, 0, 0.0, null);
        CashFlow last = flows(t).get(flows(t).size() - 1);
        assertThat(last.paymentDate()).isEqualTo(d("2028-01-17"));
        assertThat(last.accrualEnd()).isEqualTo(d("2028-01-15"));
        BondTerms adj = new BondTerms("A", BondType.FIXED, null, 0.05, 2, d("2024-01-15"), d("2028-01-15"), DayCountConvention.THIRTY_360_US,
                BusinessDayConvention.FOLLOWING, "WEEKEND", false, true, null, null, 0, 0.0, null);
        List<CashFlow> a = flows(adj);
        assertThat(a.get(a.size() - 1).accrualEnd()).isEqualTo(d("2028-01-17"));
    }
}
