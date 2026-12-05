package com.yubiquant.performance;

import com.yubiquant.api.CorrelationIdAndSecurityFilter;
import com.yubiquant.engine.calendar.WeekendOnlyCalendar;
import com.yubiquant.engine.daycount.DayCountConvention;
import com.yubiquant.engine.instrument.BondTerms;
import com.yubiquant.engine.instrument.InstrumentMaster;
import com.yubiquant.engine.marketdata.DataQualityStatus;
import com.yubiquant.engine.portfolio.PortfolioAnalyticsEngine;
import com.yubiquant.engine.portfolio.PortfolioHolding;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class PortfolioScaleAndPerformanceTest {

    @Test
    void measurePortfolioAnalyticsAt1k10kAnd100kHoldings() {
        LocalDate asOf = LocalDate.of(2026, 6, 15);
        int[] sizes = {1_000, 10_000, 100_000};
        for (int size : sizes) {
            List<PortfolioHolding> holdings = buildHoldings(size);
            // Warmup
            var warm = PortfolioAnalyticsEngine.analyze(holdings, asOf, WeekendOnlyCalendar.INSTANCE);
            assertThat(warm.positionCount()).isEqualTo(size);

            int iters = size == 100_000 ? 3 : 5;
            long[] times = new long[iters];
            for (int r = 0; r < iters; r++) {
                long t0 = System.nanoTime();
                var report = PortfolioAnalyticsEngine.analyze(holdings, asOf, WeekendOnlyCalendar.INSTANCE);
                times[r] = (System.nanoTime() - t0) / 1_000_000;
                assertThat(report.positionCount()).isEqualTo(size);
                assertThat(report.totalMarketValue().signum()).isPositive();
            }
            java.util.Arrays.sort(times);
            long min = times[0];
            long med = times[iters / 2];
            long max = times[iters - 1];
            double mean = java.util.Arrays.stream(times).average().orElse(0.0);
            double throughput = size / Math.max(0.001, med / 1000.0);
            long heapMb = (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / (1024 * 1024);
            System.out.printf("SCALE_BENCHMARK holdings=%d iters=%d min_ms=%d median_ms=%d mean_ms=%.1f max_ms=%d throughput_pos_per_sec=%.1f heap_mb=%d%n",
                    size, iters, min, med, mean, max, throughput, heapMb);
        }
    }

    @Test
    void journeyG_securityFilterEnforcesApiKeyAndRateLimit() throws Exception {
        var authFilter = new CorrelationIdAndSecurityFilter(true, "secret-key", 100);
        MockHttpServletRequest unauthReq = new MockHttpServletRequest("GET", "/api/v1/instruments");
        MockHttpServletResponse unauthResp = new MockHttpServletResponse();
        authFilter.doFilter(unauthReq, unauthResp, new MockFilterChain());
        assertThat(unauthResp.getStatus()).isEqualTo(401);
        assertThat(unauthResp.getHeader("X-Correlation-ID")).isNotBlank();
        assertThat(unauthResp.getHeader("X-Content-Type-Options")).isEqualTo("nosniff");

        MockHttpServletRequest authReq = new MockHttpServletRequest("GET", "/api/v1/instruments");
        authReq.addHeader("X-API-Key", "secret-key");
        MockHttpServletResponse authResp = new MockHttpServletResponse();
        authFilter.doFilter(authReq, authResp, new MockFilterChain());
        assertThat(authResp.getStatus()).isEqualTo(200);

        var rlFilter = new CorrelationIdAndSecurityFilter(false, "", 2);
        for (int i = 0; i < 2; i++) {
            MockHttpServletResponse okResp = new MockHttpServletResponse();
            rlFilter.doFilter(new MockHttpServletRequest("GET", "/api/v1/instruments"), okResp, new MockFilterChain());
            assertThat(okResp.getStatus()).isEqualTo(200);
        }
        MockHttpServletResponse blockedResp = new MockHttpServletResponse();
        rlFilter.doFilter(new MockHttpServletRequest("GET", "/api/v1/instruments"), blockedResp, new MockFilterChain());
        assertThat(blockedResp.getStatus()).isEqualTo(429);
    }

    private static List<PortfolioHolding> buildHoldings(int count) {
        List<PortfolioHolding> list = new ArrayList<>(count);
        for (int i = 0; i < count; i++) {
            int tenor = 3 + (i % 15);
            double coupon = 0.065 + (i % 25) * 0.001;
            BondTerms terms = BondTerms.fixed(
                    "BOND-" + i, coupon, (i % 2 == 0) ? 2 : 1,
                    LocalDate.of(2024, 1, 15),
                    LocalDate.of(2024 + tenor, 1, 15),
                    DayCountConvention.ACT_365F);
            InstrumentMaster inst = new InstrumentMaster(
                    "BOND-" + i, "ISIN-" + i, "Bond " + i,
                    "ISS-" + (i % 20), "Issuer " + (i % 20),
                    InstrumentMaster.IssuerType.CORPORATE,
                    (i % 2 == 0) ? "POWER" : "BANKING", "INR", BigDecimal.valueOf(100),
                    InstrumentMaster.TaxClassification.TAXABLE,
                    (i % 3 == 0) ? "AAA" : "AA+",
                    InstrumentMaster.Seniority.SENIOR_UNSECURED,
                    InstrumentMaster.ListingStatus.LISTED,
                    BigDecimal.valueOf(100000), BigDecimal.valueOf(100000),
                    InstrumentMaster.LiquidityTier.HIGH, terms,
                    List.of(), List.of(), List.of());
            list.add(new PortfolioHolding(inst, BigDecimal.valueOf(100000), coupon + 0.002, 50.0, DataQualityStatus.FALLBACK));
        }
        return list;
    }
}
