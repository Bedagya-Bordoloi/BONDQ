package com.yubiquant.engine.lifecycle;

import java.math.BigDecimal;
import java.util.List;

/** Explainable breakdown of all taxes applied to a bond investment lifecycle. */
public record TaxBreakdown(
        String holdingClassification,
        long holdingPeriodDays,
        BigDecimal taxableCouponIncome,
        BigDecimal taxableReinvestmentIncome,
        BigDecimal capitalGainLoss,
        BigDecimal couponTax,
        BigDecimal reinvestmentTax,
        BigDecimal capitalGainsTax,
        BigDecimal surcharge,
        BigDecimal cess,
        BigDecimal tdsDeducted,
        BigDecimal totalTax,
        List<String> taxTrace,
        String disclaimer
) {}
