package com.yubiquant.engine.lifecycle;

import com.yubiquant.engine.instrument.InstrumentMaster;
import com.yubiquant.engine.instrument.InstrumentMaster.TaxClassification;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * Configurable tax calculation engine separating tax rules from core pricing.
 * Computes coupon tax, reinvestment income tax, STCG/LTCG based on instrument
 * tax classification and listing status, plus surcharge, cess, and TDS trace.
 */
public final class TaxEngine {

    private static final int SCALE = 4;
    private static final String DISCLAIMER =
            "Estimated tax calculation based on configured investor profile and instrument classification. " +
            "For analytical purposes only; not legal or tax advice.";

    private TaxEngine() {}

    public static TaxBreakdown compute(
            InstrumentMaster instrument,
            TaxProfile profile,
            LocalDate purchaseDate,
            LocalDate exitDate,
            BigDecimal couponIncome,
            BigDecimal reinvestmentIncome,
            BigDecimal capitalGainLoss) {

        List<String> trace = new ArrayList<>();
        long holdingDays = Math.max(0, ChronoUnit.DAYS.between(purchaseDate, exitDate));
        int thresholdMonths = instrument.isListed() ? profile.listedLongTermMonths() : profile.unlistedLongTermMonths();
        LocalDate ltcgThresholdDate = purchaseDate.plusMonths(thresholdMonths);
        boolean isLongTerm = !exitDate.isBefore(ltcgThresholdDate);
        String holdingClass = isLongTerm ? "LONG_TERM" : "SHORT_TERM";

        if (profile.investorCategory() == TaxProfile.InvestorCategory.TAX_EXEMPT) {
            trace.add("Investor category is TAX_EXEMPT: 0% tax applied across all components.");
            return new TaxBreakdown(
                    "EXEMPT", holdingDays,
                    BigDecimal.ZERO, BigDecimal.ZERO, capitalGainLoss,
                    BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                    BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                    List.copyOf(trace), DISCLAIMER);
        }

        TaxClassification cls = instrument.taxClassification();
        BigDecimal taxableCoupon = (cls == TaxClassification.TAX_FREE) ? BigDecimal.ZERO : couponIncome.max(BigDecimal.ZERO);
        BigDecimal taxableReinvest = reinvestmentIncome.max(BigDecimal.ZERO);

        if (cls == TaxClassification.TAX_FREE) {
            trace.add("Instrument classification TAX_FREE: coupon income exempt from income tax.");
        } else {
            trace.add("Coupon income taxable at marginal rate " + pct(profile.marginalIncomeTaxRate()) + ".");
        }

        BigDecimal baseCouponTax = round(taxableCoupon.multiply(profile.marginalIncomeTaxRate()));
        BigDecimal baseReinvestTax = round(taxableReinvest.multiply(profile.marginalIncomeTaxRate()));

        BigDecimal capGainRate;
        if (cls == TaxClassification.INFRA_54EC && isLongTerm) {
            capGainRate = BigDecimal.ZERO;
            trace.add("INFRA_54EC long-term holding (" + holdingDays + "d >= " + thresholdMonths + "m): LTCG treated as exempt.");
        } else {
            capGainRate = isLongTerm ? profile.longTermCapitalGainsRate() : profile.shortTermCapitalGainsRate();
            trace.add("Holding period " + holdingDays + "d (" + (instrument.isListed() ? "LISTED" : "UNLISTED") +
                    ", threshold " + thresholdMonths + "m) -> " + holdingClass + " at rate " + pct(capGainRate) + ".");
        }

        BigDecimal taxableCapGain = capitalGainLoss.max(BigDecimal.ZERO);
        BigDecimal baseCapGainTax = round(taxableCapGain.multiply(capGainRate));
        if (capitalGainLoss.signum() < 0) {
            trace.add("Capital loss of " + capitalGainLoss + " incurred: capital gains tax is 0 (loss carry-forward not netted automatically).");
        }

        BigDecimal baseTax = baseCouponTax.add(baseReinvestTax).add(baseCapGainTax);
        BigDecimal surcharge = round(baseTax.multiply(profile.surchargeRate()));
        BigDecimal cess = round(baseTax.add(surcharge).multiply(profile.cessRate()));
        BigDecimal totalTax = baseTax.add(surcharge).add(cess);

        BigDecimal tds = BigDecimal.ZERO;
        if (profile.applyTds() && cls != TaxClassification.TAX_FREE && cls != TaxClassification.GSEC_EXEMPT_TDS) {
            tds = round(taxableCoupon.multiply(profile.tdsRate()));
            trace.add("TDS applicable at " + pct(profile.tdsRate()) + " on coupon income = " + tds + " (credited against total tax).");
        } else if (cls == TaxClassification.GSEC_EXEMPT_TDS) {
            trace.add("GSEC_EXEMPT_TDS: no TDS deducted at source on government security coupon.");
        }

        trace.add("Base tax = " + baseTax + ", Surcharge = " + surcharge + ", Cess = " + cess + ", Total Tax = " + totalTax + ".");

        return new TaxBreakdown(
                holdingClass,
                holdingDays,
                taxableCoupon,
                taxableReinvest,
                capitalGainLoss,
                baseCouponTax,
                baseReinvestTax,
                baseCapGainTax,
                surcharge,
                cess,
                tds,
                totalTax,
                List.copyOf(trace),
                DISCLAIMER
        );
    }

    private static BigDecimal round(BigDecimal v) {
        return v.setScale(SCALE, RoundingMode.HALF_EVEN);
    }

    private static String pct(BigDecimal rate) {
        return rate.multiply(BigDecimal.valueOf(100)).stripTrailingZeros().toPlainString() + "%";
    }
}
