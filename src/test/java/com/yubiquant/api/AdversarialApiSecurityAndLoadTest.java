package com.yubiquant.api;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Parts 11, 13, 14, 16 Adversarial REST API, Security, Observability & Concurrent Load Suite.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class AdversarialApiSecurityAndLoadTest {

    @Autowired
    private TestRestTemplate rest;

    @Test
    void observabilityOpenApiAndSecurityHeadersVerified() {
        ResponseEntity<String> docs = rest.getForEntity("/v3/api-docs", String.class);
        assertThat(docs.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(docs.getBody()).contains("/api/v1/instruments").contains("/api/v1/lifecycle/simulate");

        ResponseEntity<String> health = rest.getForEntity("/actuator/health", String.class);
        assertThat(health.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(health.getBody()).contains("UP");
        assertThat(health.getHeaders().getFirst("X-Correlation-ID")).isNotBlank();
        assertThat(health.getHeaders().getFirst("X-Content-Type-Options")).isEqualTo("nosniff");
        assertThat(health.getHeaders().getFirst("X-Frame-Options")).isEqualTo("DENY");

        ResponseEntity<String> liveness = rest.getForEntity("/actuator/health/liveness", String.class);
        assertThat(liveness.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<String> readiness = rest.getForEntity("/actuator/health/readiness", String.class);
        assertThat(readiness.getStatusCode()).isEqualTo(HttpStatus.OK);

        ResponseEntity<String> metrics = rest.getForEntity("/actuator/metrics", String.class);
        assertThat(metrics.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(metrics.getBody()).contains("jvm.memory.used");
    }

    @Test
    void adversarialInvalidInputsReturnStructuredRfc7807WithoutStackLeakage() {
        // 1. Unknown instrument -> 404 NOT_FOUND
        ResponseEntity<String> notFound = rest.getForEntity("/api/v1/instruments/DOES-NOT-EXIST-999", String.class);
        assertThat(notFound.getStatusCode()).isEqualTo(HttpStatus.NOT_FOUND);
        assertThat(notFound.getBody()).doesNotContain("at com.yubiquant");

        // 2. Negative face value & missing date -> 400 validation failure
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        String badLifecycle = "{\"instrumentId\":\"IN0020250010\",\"faceValuePurchased\":-500}";
        ResponseEntity<String> badReq = rest.exchange("/api/v1/lifecycle/simulate", HttpMethod.POST,
                new HttpEntity<>(badLifecycle, headers), String.class);
        assertThat(badReq.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
        assertThat(badReq.getBody()).doesNotContain("Exception").doesNotContain("at org.springframework");

        // 3. Invalid enum value -> 400
        String badEnum = "{\"strategy\":\"NON_EXISTENT_STRAT\",\"budget\":1000000}";
        ResponseEntity<String> badEnumResp = rest.exchange("/api/v1/optimization/run", HttpMethod.POST,
                new HttpEntity<>(badEnum, headers), String.class);
        assertThat(badEnumResp.getStatusCode()).isEqualTo(HttpStatus.BAD_REQUEST);
    }

    @Test
    void concurrentHttpLoadTestMeasuresRpsAndLatencyPercentiles() throws Exception {
        int totalRequests = 160;
        int threads = 16;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        List<Double> latenciesMs = Collections.synchronizedList(new ArrayList<>(totalRequests));
        List<Callable<Integer>> tasks = new ArrayList<>(totalRequests);

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        String lcPayload = """
                {"instrumentId":"IN0020250010","purchaseDate":"2025-04-15","faceValuePurchased":500000,
                 "exitMode":"EARLY_SALE_BY_YIELD","exitDate":"2028-04-15","exitYield":0.065,"reinvestmentRate":0.06}
                """;

        for (int i = 0; i < totalRequests; i++) {
            final int idx = i;
            tasks.add(() -> {
                long t0 = System.nanoTime();
                ResponseEntity<String> resp = (idx % 2 == 0)
                        ? rest.getForEntity("/api/v1/instruments", String.class)
                        : rest.exchange("/api/v1/lifecycle/simulate", HttpMethod.POST,
                                new HttpEntity<>(lcPayload, headers), String.class);
                latenciesMs.add((System.nanoTime() - t0) / 1_000_000.0);
                return resp.getStatusCode().value();
            });
        }

        long wallStart = System.nanoTime();
        List<Future<Integer>> futures = pool.invokeAll(tasks);
        long wallMs = (System.nanoTime() - wallStart) / 1_000_000;
        pool.shutdown();

        int errors = 0;
        for (Future<Integer> f : futures) {
            if (f.get() != 200) errors++;
        }
        Collections.sort(latenciesMs);
        double p50 = latenciesMs.get((int) (0.50 * (latenciesMs.size() - 1)));
        double p95 = latenciesMs.get((int) (0.95 * (latenciesMs.size() - 1)));
        double p99 = latenciesMs.get((int) (0.99 * (latenciesMs.size() - 1)));
        double rps = totalRequests / Math.max(0.001, wallMs / 1000.0);

        System.out.printf("HTTP_LOAD_TEST requests=%d threads=%d wall_ms=%d rps=%.1f p50_ms=%.2f p95_ms=%.2f p99_ms=%.2f errors=%d%n",
                totalRequests, threads, wallMs, rps, p50, p95, p99, errors);

        assertThat(errors).isZero();
        assertThat(p95).isLessThan(1000.0);
    }
}
