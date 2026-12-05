package com.yubiquant.engine.marketdata;

/** Explicit quality status for every market-data observation and downstream valuation. */
public enum DataQualityStatus {
    LIVE,
    DELAYED,
    EOD,
    STALE,
    FALLBACK,
    REJECTED,
    UNAVAILABLE
}
