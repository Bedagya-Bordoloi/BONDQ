package com.yubiquant.application.marketdata;

import com.yubiquant.engine.marketdata.DataProvenance;
import com.yubiquant.engine.marketdata.DataQualityStatus;
import com.yubiquant.engine.marketdata.MarketQuote;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

import java.math.BigDecimal;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Duration;
import java.time.Instant;
import java.util.HexFormat;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

/**
 * Live HTTP adapter for Indian fixed-income reference data (configurable endpoint, e.g., RBI/FBIL/CCIL).
 * Never fabricates LIVE data: if disabled, unconfigured, or unreachable, throws ProviderUnavailableException
 * so the feed service falls back to last-known-good or explicitly labelled FALLBACK data.
 */
@Component
public class RbiFbilHttpMarketDataProvider implements MarketDataProvider {

    private final boolean enabled;
    private final String endpointUrl;
    private final HttpClient httpClient;
    private final AtomicLong seq = new AtomicLong(1);

    public RbiFbilHttpMarketDataProvider(
            @Value("${yubiquant.marketdata.live-enabled:false}") boolean enabled,
            @Value("${yubiquant.marketdata.live-endpoint:https://www.fbil.org.in/}") String endpointUrl,
            @Value("${yubiquant.marketdata.timeout-ms:3000}") long timeoutMs) {
        this.enabled = enabled;
        this.endpointUrl = endpointUrl;
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofMillis(timeoutMs))
                .build();
    }

    @Override
    public String providerId() {
        return "RBI_FBIL_HTTP";
    }

    @Override
    public boolean isEnabled() {
        return enabled;
    }

    @Override
    public List<MarketQuote> fetchQuotes(List<String> instrumentIds) throws ProviderUnavailableException {
        if (!enabled) {
            throw new ProviderUnavailableException("Live HTTP market-data adapter is disabled by configuration.");
        }
        try {
            HttpRequest req = HttpRequest.newBuilder()
                    .uri(URI.create(endpointUrl))
                    .timeout(Duration.ofSeconds(4))
                    .header("Accept", "application/json, text/plain, */*")
                    .GET()
                    .build();
            HttpResponse<String> resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString());
            if (resp.statusCode() < 200 || resp.statusCode() >= 300) {
                throw new ProviderUnavailableException("HTTP " + resp.statusCode() + " from " + endpointUrl);
            }
            String body = resp.body();
            if (body == null || body.isBlank() || !body.trim().startsWith("{") && !body.trim().startsWith("[")) {
                throw new ProviderUnavailableException(
                        "Endpoint responded with non-JSON payload (status " + resp.statusCode() + "); refusing to fabricate quotes.");
            }
            // If a structured JSON feed is configured and returns quotes, parse them here.
            // Currently public HTML portals require licensed API feeds for structured instrument quotes.
            throw new ProviderUnavailableException(
                    "Structured instrument quote parser not matched for payload hash " + sha256(body));
        } catch (ProviderUnavailableException e) {
            throw e;
        } catch (Exception e) {
            throw new ProviderUnavailableException("Failed to fetch live market data: " + e.getMessage(), e);
        }
    }

    public static String sha256(String content) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(content.getBytes(StandardCharsets.UTF_8)));
        } catch (Exception e) {
            return "unknown";
        }
    }

    public static DataProvenance buildProvenance(String sourceId, String provider, String instrumentId,
                                                 Instant asOf, DataQualityStatus status, String rawPayload, long seqId) {
        return new DataProvenance(
                sourceId, provider, instrumentId, "BOND_QUOTE",
                Instant.now(), asOf, seqId, sha256(rawPayload),
                status, "INR", "PRICE_PER_100_AND_DECIMAL_YIELD", List.of(), "1.0.0");
    }
}
