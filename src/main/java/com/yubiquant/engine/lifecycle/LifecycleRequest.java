package com.yubiquant.engine.lifecycle;

import com.yubiquant.engine.curve.DiscountCurve;
import com.yubiquant.engine.instrument.InstrumentMaster;
import com.yubiquant.engine.pricing.Compounding;

import java.math.BigDecimal;
import java.time.LocalDate;

/**
 * Request to simulate a complete bond investment lifecycle from entry to maturity or early exit.
 */
public record LifecycleRequest(
        InstrumentMaster instrument,
        LocalDate purchaseDate,
        BigDecimal faceValuePurchased,
        Double entryYield,
        Double entryCleanPricePer100,
        LocalDate exitDate,
        ExitMode exitMode,
        Double exitYield,
        DiscountCurve exitCurve,
        Double exitSpreadShiftBps,
        Double manualExitCleanPricePer100,
        Compounding compounding,
        TransactionCosts entryCosts,
        TransactionCosts exitCosts,
        ReinvestmentAssumption reinvestment,
        TaxProfile taxProfile
) {
    public enum ExitMode {
        HOLD_TO_MATURITY,
        EARLY_SALE_BY_YIELD,
        EARLY_SALE_BY_CURVE,
        EARLY_SALE_MANUAL_PRICE
    }

    public LifecycleRequest {
        if (instrument == null) throw new IllegalArgumentException("instrument is required");
        if (purchaseDate == null) throw new IllegalArgumentException("purchaseDate is required");
        if (faceValuePurchased == null || faceValuePurchased.signum() <= 0) {
            throw new IllegalArgumentException("faceValuePurchased must be positive");
        }
        if (entryYield == null && entryCleanPricePer100 == null) {
            throw new IllegalArgumentException("Either entryYield or entryCleanPricePer100 is required");
        }
        LocalDate mat = instrument.terms().maturityDate();
        exitDate = exitDate == null ? mat : exitDate;
        if (exitDate.isBefore(purchaseDate)) {
            throw new IllegalArgumentException("exitDate cannot be before purchaseDate");
        }
        if (exitDate.isAfter(mat)) {
            throw new IllegalArgumentException("exitDate cannot be after maturityDate");
        }
        exitMode = exitMode == null
                ? (exitDate.equals(mat) ? ExitMode.HOLD_TO_MATURITY : ExitMode.EARLY_SALE_BY_YIELD)
                : exitMode;
        compounding = compounding == null ? Compounding.PERIODIC : compounding;
        entryCosts = entryCosts == null ? TransactionCosts.zero() : entryCosts;
        exitCosts = exitCosts == null ? TransactionCosts.zero() : exitCosts;
        reinvestment = reinvestment == null ? ReinvestmentAssumption.none() : reinvestment;
        taxProfile = taxProfile == null ? TaxProfile.defaultIndianResident30Pct() : taxProfile;
    }
}
