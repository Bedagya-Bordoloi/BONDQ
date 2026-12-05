package com.yubiquant.engine.daycount;

import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.error.ErrorCode;
import org.junit.jupiter.api.Test;

import java.time.LocalDate;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/** Golden examples from docs/financial_conventions.md section 1 (derivations shown there). */
class DayCountGoldenTest {
    private static LocalDate d(String s) {
        return LocalDate.parse(s);
    }

    @Test
    void a_thirty360Us_31stTo31st() {
        assertThat(DayCountConvention.THIRTY_360_US.impl().yearFraction(d("2024-01-31"), d("2024-07-31"))).isEqualTo(0.5);
    }

    @Test
    void b_thirtyE360_sameAsUsHere_andDiffersOnFeb28ToMar31() {
        DayCount us = DayCountConvention.THIRTY_360_US.impl();
        DayCount eu = DayCountConvention.THIRTY_E_360.impl();
        assertThat(eu.yearFraction(d("2024-01-31"), d("2024-07-31"))).isEqualTo(0.5);
        assertThat(us.yearFraction(d("2024-02-28"), d("2024-03-31"))).isEqualTo(33.0 / 360);
        assertThat(eu.yearFraction(d("2024-02-28"), d("2024-03-31"))).isEqualTo(32.0 / 360);
    }

    @Test
    void thirty360Us_hasNoFebruaryEndOfMonthRule() {
        // ISDA EOM would treat Feb 29 as 30; Bond Basis leaves D1 = 29
        assertThat(DayCountConvention.THIRTY_360_US.impl().yearFraction(d("2024-02-29"), d("2024-08-31"))).isEqualTo(182.0 / 360);
    }

    @Test
    void c_act360() {
        assertThat(DayCountConvention.ACT_360.impl().yearFraction(d("2024-01-01"), d("2024-07-01"))).isEqualTo(182.0 / 360);
    }

    @Test
    void d_act365f() {
        assertThat(DayCountConvention.ACT_365F.impl().yearFraction(d("2024-01-01"), d("2024-07-01"))).isEqualTo(182.0 / 365);
    }

    @Test
    void e_actActIsda_splitsAtYearEnd() {
        assertThat(DayCountConvention.ACT_ACT_ISDA.impl().yearFraction(d("2023-07-01"), d("2024-07-01")))
                .isEqualTo(184.0 / 365 + 182.0 / 366);
        assertThat(DayCountConvention.ACT_ACT_ISDA.impl().yearFraction(d("2024-07-01"), d("2023-07-01")))
                .isEqualTo(-(184.0 / 365 + 182.0 / 366));
    }

    @Test
    void f_actActIcma_withinReferencePeriod() {
        ReferencePeriod ref = new ReferencePeriod(d("2024-01-15"), d("2024-07-15"));
        assertThat(DayCountConvention.ACT_ACT_ICMA.impl().yearFraction(d("2024-01-15"), d("2024-04-15"), ref, 2)).isEqualTo(0.25);
        assertThat(DayCountConvention.ACT_ACT_ICMA.impl().yearFraction(d("2024-01-15"), d("2024-07-15"), ref, 2)).isEqualTo(0.5);
    }

    @Test
    void icma_longFirstStub_usesNotionalPeriods() {
        // accrual 2023-11-01 .. 2024-07-15, ref = [2024-01-15, 2024-07-15]; notional period [2023-07-15, 2024-01-15] (184 days)
        ReferencePeriod ref = new ReferencePeriod(d("2024-01-15"), d("2024-07-15"));
        double yf = DayCountConvention.ACT_ACT_ICMA.impl().yearFraction(d("2023-11-01"), d("2024-07-15"), ref, 2);
        assertThat(yf).isCloseTo(75.0 / (2 * 184) + 0.5, org.assertj.core.data.Offset.offset(1e-15));
    }

    @Test
    void icma_longLastStub_countsWholeNotionalPeriods() {
        ReferencePeriod ref = new ReferencePeriod(d("2024-01-15"), d("2024-07-15"));
        double yf = DayCountConvention.ACT_ACT_ICMA.impl().yearFraction(d("2024-01-15"), d("2024-09-15"), ref, 2);
        // full regular period (0.5) + 62 days of the notional period [2024-07-15, 2025-01-15] (184 days)
        assertThat(yf).isCloseTo(0.5 + 62.0 / (2 * 184), org.assertj.core.data.Offset.offset(1e-15));
    }

    @Test
    void icma_withoutReferencePeriod_isTypedError() {
        assertThatThrownBy(() -> DayCountConvention.ACT_ACT_ICMA.impl().yearFraction(d("2024-01-01"), d("2024-07-01")))
                .isInstanceOf(EngineException.ConventionException.class)
                .extracting(e -> ((EngineException) e).code()).isEqualTo(ErrorCode.MISSING_REFERENCE_PERIOD);
    }
}
