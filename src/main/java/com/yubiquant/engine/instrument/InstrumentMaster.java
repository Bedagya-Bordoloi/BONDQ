package com.yubiquant.engine.instrument;

import java.math.BigDecimal;
import java.util.List;

/**
 * Full institutional instrument master record wrapping {@link BondTerms} with
 * issuer, credit, tax, liquidity, lot-size, and optional call/put/amortization metadata.
 */
public record InstrumentMaster(
        String instrumentId,
        String isin,
        String bondName,
        String issuerId,
        String issuerName,
        IssuerType issuerType,
        String sector,
        String currency,
        BigDecimal redemptionAmountPer100,
        TaxClassification taxClassification,
        String creditRating,
        Seniority seniority,
        ListingStatus listingStatus,
        BigDecimal minimumLotSize,
        BigDecimal lotIncrement,
        LiquidityTier liquidityTier,
        BondTerms terms,
        List<CallPutScheduleEntry> callSchedule,
        List<CallPutScheduleEntry> putSchedule,
        List<AmortizationEntry> amortizationSchedule
) {
    public enum IssuerType {
        SOVEREIGN, STATE_GOVT, PSU, CORPORATE, NBFC, BANK, FINANCIAL
    }

    public enum TaxClassification {
        TAXABLE, TAX_FREE, GSEC_EXEMPT_TDS, INFRA_54EC, ZERO_COUPON_SPECIFIED
    }

    public enum Seniority {
        SENIOR_SECURED, SENIOR_UNSECURED, SUBORDINATED, TIER_2, AT1
    }

    public enum ListingStatus {
        LISTED, UNLISTED, PRIVATE_PLACEMENT
    }

    public enum LiquidityTier {
        HIGH, MEDIUM, LOW, ILLIQUID
    }

    public InstrumentMaster {
        if (instrumentId == null || instrumentId.isBlank()) {
            instrumentId = terms != null ? terms.bondId() : "";
        }
        if (terms == null) {
            throw new IllegalArgumentException("terms are required");
        }
        currency = (currency == null || currency.isBlank()) ? "INR" : currency.toUpperCase();
        redemptionAmountPer100 = redemptionAmountPer100 == null ? BigDecimal.valueOf(100) : redemptionAmountPer100;
        issuerType = issuerType == null ? IssuerType.CORPORATE : issuerType;
        taxClassification = taxClassification == null ? TaxClassification.TAXABLE : taxClassification;
        creditRating = (creditRating == null || creditRating.isBlank()) ? "UNRATED" : creditRating.toUpperCase();
        seniority = seniority == null ? Seniority.SENIOR_UNSECURED : seniority;
        listingStatus = listingStatus == null ? ListingStatus.LISTED : listingStatus;
        minimumLotSize = minimumLotSize == null ? BigDecimal.valueOf(100) : minimumLotSize;
        lotIncrement = lotIncrement == null ? minimumLotSize : lotIncrement;
        liquidityTier = liquidityTier == null ? LiquidityTier.MEDIUM : liquidityTier;
        callSchedule = callSchedule == null ? List.of() : List.copyOf(callSchedule);
        putSchedule = putSchedule == null ? List.of() : List.copyOf(putSchedule);
        amortizationSchedule = amortizationSchedule == null ? List.of() : List.copyOf(amortizationSchedule);
    }

    public boolean isCallable() {
        return !callSchedule.isEmpty();
    }

    public boolean isPuttable() {
        return !putSchedule.isEmpty();
    }

    public boolean isAmortizing() {
        return !amortizationSchedule.isEmpty();
    }

    public boolean isListed() {
        return listingStatus == ListingStatus.LISTED;
    }
}
