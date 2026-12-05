package com.yubiquant.api;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.time.Instant;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Production operational filter providing:
 * - Correlation ID propagation (X-Correlation-ID) + SLF4J MDC
 * - Security headers (X-Content-Type-Options, X-Frame-Options, Referrer-Policy)
 * - Configurable API-key authentication for /api/** and /v1/** when enabled
 * - Per-client fixed-window rate limiting returning RFC 7807 429 Too Many Requests
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class CorrelationIdAndSecurityFilter extends OncePerRequestFilter {

    private final boolean apiKeyEnabled;
    private final String expectedApiKey;
    private final int rateLimitPerMinute;

    private record WindowCounter(long minuteEpoch, AtomicInteger count) {}
    private final Map<String, WindowCounter> rateWindows = new ConcurrentHashMap<>();

    public CorrelationIdAndSecurityFilter(
            @Value("${yubiquant.security.api-key-enabled:false}") boolean apiKeyEnabled,
            @Value("${yubiquant.security.api-key:}") String expectedApiKey,
            @Value("${yubiquant.security.rate-limit-per-minute:600}") int rateLimitPerMinute) {
        this.apiKeyEnabled = apiKeyEnabled;
        this.expectedApiKey = expectedApiKey;
        this.rateLimitPerMinute = rateLimitPerMinute;
    }

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
            throws ServletException, IOException {

        String corrId = request.getHeader("X-Correlation-ID");
        if (corrId == null || corrId.isBlank()) {
            corrId = UUID.randomUUID().toString();
        }
        MDC.put("correlationId", corrId);
        response.setHeader("X-Correlation-ID", corrId);
        response.setHeader("X-Content-Type-Options", "nosniff");
        response.setHeader("X-Frame-Options", "DENY");
        response.setHeader("Referrer-Policy", "strict-origin-when-cross-origin");

        try {
            String path = request.getRequestURI();
            boolean isApi = path.startsWith("/api/") || path.startsWith("/v1/");

            if (isApi && apiKeyEnabled) {
                String provided = request.getHeader("X-API-Key");
                if (expectedApiKey == null || expectedApiKey.isBlank() || !expectedApiKey.equals(provided)) {
                    writeProblem(response, 401, "UNAUTHORIZED", "Missing or invalid X-API-Key header.", corrId);
                    return;
                }
            }

            if (isApi && rateLimitPerMinute > 0) {
                String clientKey = request.getRemoteAddr();
                long minute = Instant.now().getEpochSecond() / 60;
                WindowCounter wc = rateWindows.compute(clientKey, (k, v) ->
                        (v == null || v.minuteEpoch() != minute) ? new WindowCounter(minute, new AtomicInteger(0)) : v);
                if (wc.count().incrementAndGet() > rateLimitPerMinute) {
                    writeProblem(response, 429, "RATE_LIMIT_EXCEEDED",
                            "Rate limit of " + rateLimitPerMinute + " requests/minute exceeded.", corrId);
                    return;
                }
            }

            filterChain.doFilter(request, response);
        } finally {
            MDC.remove("correlationId");
        }
    }

    private static void writeProblem(HttpServletResponse response, int status, String code, String detail, String corrId)
            throws IOException {
        response.setStatus(status);
        response.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        response.getWriter().write(
                "{\"type\":\"about:blank\",\"title\":\"" + code + "\",\"status\":" + status +
                ",\"detail\":\"" + detail.replace("\"", "'") + "\",\"correlationId\":\"" + corrId + "\"}");
    }
}
