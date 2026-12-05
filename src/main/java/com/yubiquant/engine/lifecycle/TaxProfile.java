package com.yubiquant.engine.lifecycle;

import java.math.BigDecimal;

/**
 * Configurable investor tax profile. Rates are expressed as decimals (e.g., 0.30 = 30%).
 * Supports Indian fixed-income tax structures as well as custom jurisdictions.
 */
public record TaxProfile(
        String jurisdiction,
        InvestorCategory investorCategory,
        BigDecimal marginalIncomeTaxRate,
        BigDecimal shortTermCapitalGainsRate,
        BigDecimal longTermCapitalGainsRate,
        int listedLongTermMonths,
        int unlistedLongTermMonths,
        BigDecimal surchargeRate,
        BigDecimal cessRate,
        boolean applyTds,
        BigDecimal tdsRate
) {
    public enum InvestorCategory {
        RESIDENT_INDIVIDUAL, CORPORATE, NRI, FPI, TAX_EXEMPT
    }

    public TaxProfile {
        jurisdiction = (jurisdiction == null || jurisdiction.isBlank()) ? "IN" : jurisdiction.toUpperCase();
        investorCategory = investorCategory == null ? InvestorCategory.RESIDENT_INDIVIDUAL : investorCategory;
        marginalIncomeTaxRate = nonNullNonNeg(marginalIncomeTaxRate, "0.30");
        shortTermCapitalGainsRate = nonNullNonNeg(shortTermCapitalGainsRate, marginalIncomeTaxRate.toPlainString());
        longTermCapitalGainsRate = nonNullNonNeg(longTermCapitalGainsRate, "0.125");
        listedLongTermMonths = listedLongTermMonths <= 0 ? 12 : listedLongTermMonths;
        unlistedLongTermMonths = unlistedLongTermMonths <= 0 ? 24 : unlistedLongTermMonths;
        surchargeRate = nonNullNonNeg(surchargeRate, "0.00");
        cessRate = nonNullNonNeg(cessRate, "0.04");
        tdsRate = nonNullNonNeg(tdsRate, "0.10");
    }

    public static TaxProfile defaultIndianResident30Pct() {
        return new TaxProfile(
                "IN",
                InvestorCategory.RESIDENT_INDIVIDUAL,
                new BigDecimal("0.30"),
                new BigDecimal("0.30"),
                new BigDecimal("0.125"),
                12,
                24,
                BigDecimal.ZERO,
                new BigDecimal("0.04"),
                true,
                new BigDecimal("0.10")
        );
    }

    public static TaxProfile taxExempt() {
        return new TaxProfile(
                "IN",
                InvestorCategory.TAX_EXEMPT,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                12,
                24,
                BigDecimal.ZERO,
                BigDecimal.ZERO,
                false,
                BigDecimal.ZERO
        );
    }

    private static BigDecimal nonNullNonNeg(BigDecimal v, String def) {
        BigDecimal val = v == null ? new BigDecimal(def) : v;
        if (val.signum() < 0 || val.compareTo(BigDecimal.ONE) > 0) {
            throw new IllegalArgumentException("Tax rate must be in [0, 1], got " + val);
        }
        return val;
    }
}
