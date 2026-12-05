package com.yubiquant.application.marketdata;

import com.yubiquant.engine.marketdata.MarketQuote;

import java.time.Instant;
import java.util.List;

/** Provider-independent interface for market-data adapters. */
public interface MarketDataProvider {

    String providerId();

    /** Fetch latest quotes for requested instrument IDs; throws ProviderUnavailableException on failure. */
    List<MarketQuote> fetchQuotes(List<String> instrumentIds) throws ProviderUnavailableException;

    boolean isEnabled();

    record ProviderStatus(
            String providerId,
            boolean enabled,
            String circuitState,
            int consecutiveFailures,
            Instant lastSuccessAt,
            Instant lastFailureAt,
            String lastError
    ) {}

    class ProviderUnavailableException extends Exception {
        public ProviderUnavailableException(String message) {
            super(message);
        }

        public ProviderUnavailableException(String message, Throwable cause) {
            super(message, cause);
        }
    }
}
