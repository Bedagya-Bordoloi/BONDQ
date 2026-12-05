package com.yubiquant.engine.marketdata;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Canonical normalized market observation supporting EOD, Intraday, and Real-Time feeds.
 * Missing fields remain null; never synthesized.
 */
public record CanonicalMarketObservation(
        UUID observationId,
        String isin,
        String instrumentId,
        String providerId,
        DeliveryMode deliveryMode,
        LocalDate marketDate,
        Instant marketTimestamp,
        Instant publicationTimestamp,
        Instant ingestionTimestamp,
        BigDecimal bidPrice,
        BigDecimal bidYield,
        BigDecimal bidQty,
        BigDecimal offerPrice,
        BigDecimal offerYield,
        BigDecimal offerQty,
        BigDecimal lastTradedPrice,
        BigDecimal lastTradedYield,
        BigDecimal tradedValueCr,
        Integer numTrades,
        BigDecimal cleanPrice,
        BigDecimal dirtyPrice,
        BigDecimal accruedInterest,
        String currency,
        DataQualityStatus qualityStatus,
        String statusReason,
        String sourceFile,
        String sourceRecordId,
        String rawRecordHash,
        String normalizedRecordHash,
        long sequenceId
) {
    public CanonicalMarketObservation withStatus(DataQualityStatus status, String reason) {
        return new CanonicalMarketObservation(
                observationId, isin, instrumentId, providerId, deliveryMode, marketDate,
                marketTimestamp, publicationTimestamp, ingestionTimestamp,
                bidPrice, bidYield, bidQty, offerPrice, offerYield, offerQty,
                lastTradedPrice, lastTradedYield, tradedValueCr, numTrades,
                cleanPrice, dirtyPrice, accruedInterest, currency,
                status, reason, sourceFile, sourceRecordId, rawRecordHash, normalizedRecordHash, sequenceId);
    }
}
