package com.yubiquant.engine.marketdata;

import java.math.BigDecimal;

/** Normalized bond market-data quote with full provenance. */
public record MarketQuote(
        String instrumentId,
        BigDecimal cleanPricePer100,
        BigDecimal dirtyPricePer100,
        BigDecimal yieldRate,
        BigDecimal creditSpreadBps,
        String rating,
        DataProvenance provenance
) {
    public MarketQuote withProvenance(DataProvenance updated) {
        return new MarketQuote(instrumentId, cleanPricePer100, dirtyPricePer100,
                yieldRate, creditSpreadBps, rating, updated);
    }
}
