package com.yubiquant.adversarial;

import com.yubiquant.engine.calendar.WeekendOnlyCalendar;
import com.yubiquant.engine.curve.CurvePoint;
import com.yubiquant.engine.curve.CurveSnapshot;
import com.yubiquant.engine.curve.DiscountCurve;
import com.yubiquant.engine.curve.InterpolationMethod;
import com.yubiquant.engine.daycount.DayCountConvention;
import com.yubiquant.engine.instrument.BondTerms;
import com.yubiquant.engine.instrument.InstrumentMaster;
import com.yubiquant.engine.lifecycle.DatedCashFlow;
import com.yubiquant.engine.lifecycle.LifecycleRequest;
import com.yubiquant.engine.lifecycle.LifecycleResult;
import com.yubiquant.engine.lifecycle.LifecycleSimulator;
import com.yubiquant.engine.lifecycle.ReinvestmentAssumption;
import com.yubiquant.engine.lifecycle.TaxEngine;
import com.yubiquant.engine.lifecycle.TaxProfile;
import com.yubiquant.engine.lifecycle.TransactionCosts;
import com.yubiquant.engine.lifecycle.XirrSolver;
import com.yubiquant.engine.pricing.Compounding;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Part 3 Adversarial Lifecycle, Tax & XIRR Suite.
 */
class AdversarialLifecycleTest {

    private static InstrumentMaster bond(InstrumentMaster.TaxClassification taxCls, InstrumentMaster.ListingStatus listing) {
        BondTerms terms = BondTerms.fixed("LC-BOND", 0.08, 2,
                LocalDate.of(2025, 1, 15), LocalDate.of(2030, 1, 15), DayCountConvention.ACT_365F);
        return new InstrumentMaster(
                "LC-BOND", "INE0001", "8% Corp 2030", "CORP", "Corp Ltd",
                InstrumentMaster.IssuerType.CORPORATE, "INFRA", "INR", BigDecimal.valueOf(100),
                taxCls, "AA", InstrumentMaster.Seniority.SENIOR_SECURED, listing,
                BigDecimal.valueOf(100000), BigDecimal.valueOf(100000),
                InstrumentMaster.LiquidityTier.MEDIUM, terms, List.of(), List.of(), List.of());
    }

    @Test
    void curveBasedEarlyExitAndBetweenCouponSettlementReconcile() {
        InstrumentMaster inst = bond(InstrumentMaster.TaxClassification.TAXABLE, InstrumentMaster.ListingStatus.LISTED);
        LocalDate exitDate = LocalDate.of(2027, 4, 20); // between coupons
        CurveSnapshot snap = CurveSnapshot.create(exitDate, "EXIT-CURVE",
                List.of(new CurvePoint(180, 0.060), new CurvePoint(365, 0.062),
                        new CurvePoint(1095, 0.065), new CurvePoint(1825, 0.068)),
                Compounding.CONTINUOUS);
        DiscountCurve exitCurve = new DiscountCurve(snap, InterpolationMethod.LINEAR_ZERO, true);

        LifecycleRequest req = new LifecycleRequest(
                inst, LocalDate.of(2025, 3, 10), new BigDecimal("500000"),
                null, 99.50, exitDate, LifecycleRequest.ExitMode.EARLY_SALE_BY_CURVE,
                null, exitCurve, 50.0, null, Compounding.PERIODIC,
                TransactionCosts.standardIndianInstitutional(), TransactionCosts.standardIndianInstitutional(),
                ReinvestmentAssumption.atRate(0.065), TaxProfile.defaultIndianResident30Pct());

        LifecycleResult res = LifecycleSimulator.simulate(req, WeekendOnlyCalendar.INSTANCE);
        assertThat(res.exitValuationSource()).contains("ENGINE_CURVE_VALUATION");
        assertThat(res.entry().accruedInterestPer100().signum()).isPositive();
        assertThat(res.exit().accruedInterestPer100().signum()).isPositive();
        assertThat(res.tax().holdingClassification()).isEqualTo("LONG_TERM"); // > 12m listed
        assertThat(res.xirr().status()).isEqualTo(XirrSolver.Status.CONVERGED);
    }

    @Test
    void indianTaxClassificationDifferentiatesListedUnlistedTaxFreeAndInfra54EC() {
        var profile = TaxProfile.defaultIndianResident30Pct();
        LocalDate buy = LocalDate.of(2025, 1, 15);
        LocalDate sell18m = LocalDate.of(2026, 8, 15); // 19 months: LONG_TERM for listed (12m), SHORT_TERM for unlisted (24m)

        var listedTax = TaxEngine.compute(bond(InstrumentMaster.TaxClassification.TAXABLE, InstrumentMaster.ListingStatus.LISTED),
                profile, buy, sell18m, new BigDecimal("10000"), BigDecimal.ZERO, new BigDecimal("20000"));
        var unlistedTax = TaxEngine.compute(bond(InstrumentMaster.TaxClassification.TAXABLE, InstrumentMaster.ListingStatus.UNLISTED),
                profile, buy, sell18m, new BigDecimal("10000"), BigDecimal.ZERO, new BigDecimal("20000"));
        var taxFree = TaxEngine.compute(bond(InstrumentMaster.TaxClassification.TAX_FREE, InstrumentMaster.ListingStatus.LISTED),
                profile, buy, sell18m, new BigDecimal("10000"), BigDecimal.ZERO, new BigDecimal("20000"));
        var infra54ec = TaxEngine.compute(bond(InstrumentMaster.TaxClassification.INFRA_54EC, InstrumentMaster.ListingStatus.LISTED),
                profile, buy, sell18m, new BigDecimal("10000"), BigDecimal.ZERO, new BigDecimal("20000"));

        assertThat(listedTax.holdingClassification()).isEqualTo("LONG_TERM");
        assertThat(unlistedTax.holdingClassification()).isEqualTo("SHORT_TERM");
        assertThat(unlistedTax.capitalGainsTax()).isGreaterThan(listedTax.capitalGainsTax());
        assertThat(taxFree.couponTax()).isEqualByComparingTo(BigDecimal.ZERO);
        assertThat(infra54ec.capitalGainsTax()).isEqualByComparingTo(BigDecimal.ZERO);
    }

    @Test
    void xirrHandlesMultipleSignChangesNearZeroAndInvalidTaxRatesRejected() {
        var multiSign = List.of(
                new DatedCashFlow(LocalDate.of(2025, 1, 1), new BigDecimal("-1000")),
                new DatedCashFlow(LocalDate.of(2025, 7, 1), new BigDecimal("600")),
                new DatedCashFlow(LocalDate.of(2026, 1, 1), new BigDecimal("-200")),
                new DatedCashFlow(LocalDate.of(2026, 7, 1), new BigDecimal("700"))
        );
        XirrSolver.XirrResult res = XirrSolver.solve(multiSign);
        assertThat(res.status()).isEqualTo(XirrSolver.Status.CONVERGED);
        assertThat(res.multipleRootsPossible()).isTrue();

        assertThatThrownBy(() -> new TaxProfile("IN", TaxProfile.InvestorCategory.RESIDENT_INDIVIDUAL,
                new BigDecimal("1.50"), BigDecimal.ZERO, BigDecimal.ZERO, 12, 24,
                BigDecimal.ZERO, BigDecimal.ZERO, false, BigDecimal.ZERO))
                .isInstanceOf(IllegalArgumentException.class);
    }
}
