package com.yubiquant.engine.marketdata;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;

/** Canonical ISIN-keyed Indian debt instrument master record. */
public record MarketInstrument(
        String isin,
        String sectype,
        String securityCode,
        String issueName,
        String issueDesc,
        String issuer,
        IssuerCategory issuerCategory,
        BigDecimal couponRate,
        Integer couponFrequency,
        LocalDate issueDate,
        LocalDate maturityDate,
        BigDecimal faceValue,
        String creditRating,
        String ratingAgency,
        String currency,
        String listingStatus,
        LocalDate lastTradedDate,
        BigDecimal lastTradedPrice,
        String sourceProvider,
        Instant updatedAt
) {
    public enum IssuerCategory {
        CENTRAL_GOVT, STATE_GOVT, TBILL, PSU, CORPORATE, NBFC, BANK, CP, OTHER
    }

    public static IssuerCategory classifySectype(String sectype) {
        if (sectype == null) return IssuerCategory.OTHER;
        return switch (sectype.trim().toUpperCase()) {
            case "GS", "GF", "GZ" -> IssuerCategory.CENTRAL_GOVT;
            case "SG" -> IssuerCategory.STATE_GOVT;
            case "TB", "TS" -> IssuerCategory.TBILL;
            case "PT", "PG", "PF", "PI", "PO", "PR", "PZ" -> IssuerCategory.PSU;
            case "CP" -> IssuerCategory.CP;
            case "ID", "IF" -> IssuerCategory.BANK;
            case "DB", "DC", "DG", "DM", "DP", "BB", "BG", "BP" -> IssuerCategory.CORPORATE;
            default -> IssuerCategory.OTHER;
        };
    }
}
