package com.yubiquant.api;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yubiquant.infrastructure.memory.InMemoryValuationStore;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.util.UUID;

import static org.assertj.core.api.Assertions.assertThat;

/** Every endpoint's happy path, every ErrorCode path reachable over HTTP, replay match and forced mismatch. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {"yubiquant.batch.cap=50", "yubiquant.repo-root=."})
class ApiIntegrationTest {
    private static final String BOND = """
            {"bondId":"API-1","type":"FIXED","couponRate":0.0725,"frequency":2,"issueDate":"2024-01-15",
             "maturityDate":"2034-01-15","dayCount":"THIRTY_360_US","businessDayConvention":"MODIFIED_FOLLOWING","calendar":"NSE"}""";
    private static final String CURVE = """
            {"asOf":"2026-12-01","source":"it","points":[{"tenorDays":1,"zeroRate":0.065},{"tenorDays":365,"zeroRate":0.068},
             {"tenorDays":3650,"zeroRate":0.072},{"tenorDays":10950,"zeroRate":0.074}]}""";

    @Autowired TestRestTemplate http;
    @Autowired ObjectMapper json;
    @Autowired InMemoryValuationStore store;

    private ResponseEntity<JsonNode> post(String path, String body) {
        HttpHeaders h = new HttpHeaders();
        h.setContentType(MediaType.APPLICATION_JSON);
        return http.exchange(path, HttpMethod.POST, new HttpEntity<>(body, h), JsonNode.class);
    }

    private static void problem(ResponseEntity<JsonNode> r, int status, String code) {
        assertThat(r.getStatusCode().value()).as(String.valueOf(r.getBody())).isEqualTo(status);
        assertThat(r.getBody().get("code").asText()).isEqualTo(code);
        assertThat(r.getBody().has("type") && r.getBody().has("title") && r.getBody().has("instance")).isTrue();
    }

    @Test
    void cashflowsPriceYieldRiskRoundTrip() {
        ResponseEntity<JsonNode> cf = post("/v1/bonds/cashflows", "{\"terms\":" + BOND + "}");
        assertThat(cf.getStatusCode().value()).isEqualTo(200);
        assertThat(cf.getBody().get("count").asInt()).isEqualTo(20);

        ResponseEntity<JsonNode> p = post("/v1/bonds/price", "{\"terms\":" + BOND + ",\"settlementDate\":\"2026-12-07\",\"yield\":0.071}");
        assertThat(p.getStatusCode().value()).isEqualTo(200);
        JsonNode pb = p.getBody();
        assertThat(pb.get("dirtyPrice").decimalValue())
                .isEqualByComparingTo(pb.get("cleanPrice").decimalValue().add(pb.get("accruedInterest").decimalValue()));
        UUID id = UUID.fromString(pb.get("valuationId").asText());

        ResponseEntity<JsonNode> y = post("/v1/bonds/yield", "{\"terms\":" + BOND + ",\"settlementDate\":\"2026-12-07\",\"cleanPrice\":"
                + pb.get("cleanPrice").asText() + "}");
        assertThat(y.getBody().get("yield").asDouble()).isCloseTo(0.071, org.assertj.core.data.Offset.offset(1e-8));

        ResponseEntity<JsonNode> risk = post("/v1/bonds/risk", "{\"terms\":" + BOND + ",\"settlementDate\":\"2026-12-07\",\"yield\":0.071,\"notional\":1000000}");
        assertThat(risk.getBody().get("shockTable").size()).isEqualTo(10);
        assertThat(risk.getBody().get("convexity").asDouble()).isPositive();

        ResponseEntity<JsonNode> audit = http.getForEntity("/v1/valuations/" + id, JsonNode.class);
        assertThat(audit.getBody().get("kind").asText()).isEqualTo("PRICE");
        ResponseEntity<JsonNode> replay = post("/v1/valuations/" + id + "/replay", "");
        assertThat(replay.getBody().get("match").asBoolean()).isTrue();
    }

    @Test
    void replayDetectsTamperedRecord() {
        ResponseEntity<JsonNode> p = post("/v1/bonds/price", "{\"terms\":" + BOND + ",\"settlementDate\":\"2026-12-07\",\"yield\":0.07}");
        UUID id = UUID.fromString(p.getBody().get("valuationId").asText());
        store.tamperOutputHashForTest(id, "0".repeat(64));
        ResponseEntity<JsonNode> r = post("/v1/valuations/" + id + "/replay", "");
        problem(r, 409, "REPLAY_MISMATCH");
        assertThat(r.getBody().get("storedOutputHash").asText()).isEqualTo("0".repeat(64));
        assertThat(r.getBody().get("recomputedOutputHash").asText()).hasSize(64);
    }

    @Test
    void curveUploadIsIdempotentAndPricesWithZSpread() {
        ResponseEntity<JsonNode> a = post("/v1/curves", CURVE);
        ResponseEntity<JsonNode> b = post("/v1/curves", CURVE);
        String v = a.getBody().get("versionId").asText();
        assertThat(b.getBody().get("versionId").asText()).isEqualTo(v);
        assertThat(http.getForEntity("/v1/curves/" + v, JsonNode.class).getBody().get("status").asText()).isEqualTo("ACTIVE");
        ResponseEntity<JsonNode> cp = post("/v1/bonds/price-from-curve", "{\"terms\":" + BOND + ",\"settlementDate\":\"2026-12-07\",\"curveVersionId\":\""
                + v + "\",\"marketDirtyPrice\":99.0}");
        assertThat(cp.getStatusCode().value()).isEqualTo(200);
        assertThat(cp.getBody().has("zSpread")).isTrue();
        problem(post("/v1/bonds/price-from-curve", "{\"terms\":" + BOND + ",\"settlementDate\":\"2026-12-07\",\"curveVersionId\":\""
                + v + "\",\"compounding\":\"ANNUAL\"}"), 422, "INVALID_TERMS");
        problem(post("/v1/bonds/price-from-curve", "{\"terms\":" + BOND + ",\"settlementDate\":\"2026-12-07\",\"curveVersionId\":\"cv-unknown\"}"),
                409, "STALE_SNAPSHOT");
    }

    @Test
    void rejectedCurveNeverPrices() {
        String bad = "{\"asOf\":\"2026-12-01\",\"points\":[{\"tenorDays\":365,\"zeroRate\":0.09},{\"tenorDays\":730,\"zeroRate\":0.04}]}";
        JsonNode c = post("/v1/curves", bad).getBody();
        assertThat(c.get("status").asText()).isEqualTo("REJECTED");
        problem(post("/v1/bonds/price-from-curve", "{\"terms\":" + BOND + ",\"settlementDate\":\"2026-12-07\",\"curveVersionId\":\""
                + c.get("versionId").asText() + "\"}"), 409, "STALE_SNAPSHOT");
    }

    @Test
    void curveRangeExceededUnlessFlatExtrapolationAllowed() {
        String shortCurve = "{\"asOf\":\"2026-12-01\",\"points\":[{\"tenorDays\":1,\"zeroRate\":0.06},{\"tenorDays\":365,\"zeroRate\":0.065}]}";
        String v = post("/v1/curves", shortCurve).getBody().get("versionId").asText();
        String req = "{\"terms\":" + BOND + ",\"settlementDate\":\"2026-12-07\",\"curveVersionId\":\"" + v + "\"";
        problem(post("/v1/bonds/price-from-curve", req + "}"), 422, "CURVE_RANGE_EXCEEDED");
        assertThat(post("/v1/bonds/price-from-curve", req + ",\"allowFlatExtrapolation\":true}").getBody().get("extrapolated").asBoolean()).isTrue();
    }

    @Test
    void batchPreservesOrderAndReportsTypedErrors() {
        StringBuilder sb = new StringBuilder("{\"items\":[");
        for (int i = 0; i < 20; i++) {
            String freq = i == 7 ? "0" : "2";
            sb.append(i > 0 ? "," : "").append("{\"terms\":{\"bondId\":\"B").append(i)
                    .append("\",\"type\":\"FIXED\",\"couponRate\":0.06,\"frequency\":").append(freq)
                    .append(",\"issueDate\":\"2024-01-15\",\"maturityDate\":\"2030-01-15\",\"dayCount\":\"ACT_365F\"},")
                    .append("\"settlementDate\":\"2026-12-07\",\"yield\":").append(0.05 + i / 1000.0).append("}");
        }
        JsonNode r = post("/v1/batch/price", sb.append("]}").toString()).getBody();
        assertThat(r.get("count").asInt()).isEqualTo(20);
        assertThat(r.get("failed").asInt()).isEqualTo(1);
        for (int i = 0; i < 20; i++) {
            assertThat(r.get("results").get(i).get("bondId").asText()).isEqualTo("B" + i);
        }
        assertThat(r.get("results").get(7).get("errorCode").asText()).isEqualTo("INVALID_TERMS");
        assertThat(r.get("outputHash").asText()).hasSize(64);
    }

    @Test
    void batchTooLarge() {
        StringBuilder sb = new StringBuilder("{\"items\":[");
        for (int i = 0; i < 51; i++) {
            sb.append(i > 0 ? "," : "").append("{\"terms\":" + BOND + ",\"settlementDate\":\"2026-12-07\",\"yield\":0.07}");
        }
        problem(post("/v1/batch/price", sb.append("]}").toString()), 413, "BATCH_TOO_LARGE");
    }

    @Test
    void demandFitAndClear() {
        StringBuilder rows = new StringBuilder("[");
        double[] prices = {94, 96, 98, 100, 102, 104, 106};
        for (int i = 0; i < prices.length; i++) {
            double q = 5000 * Math.pow(prices[i] / 100, -2.5) * (1 + (i % 2 == 0 ? 0.004 : -0.004));
            rows.append(i > 0 ? "," : "").append("{\"price\":").append(prices[i]).append(",\"quantity\":").append(q).append("}");
        }
        JsonNode fit = post("/v1/demand/fit", "{\"rows\":" + rows + "]}").getBody();
        assertThat(fit.get("elasticity").asDouble()).isCloseTo(2.5, org.assertj.core.data.Offset.offset(0.05));
        JsonNode clear = post("/v1/demand/clear", "{\"fit\":" + fit + ",\"supply\":4000,\"templateTerms\":" + BOND.replace("2024-01-15", "2026-12-07")
                .replace("2034-01-15", "2031-12-07") + ",\"settlementDate\":\"2026-12-07\"}").getBody();
        assertThat(clear.get("clearingPrice").asDouble()).isGreaterThan(100);
        assertThat(clear.has("impliedYield") && clear.has("impliedParCoupon")).isTrue();
        problem(post("/v1/demand/fit", "{\"rows\":[]}"), 422, "DEMAND_FIT_REJECTED");
    }

    @Test
    void errorPathsAreTypedProblemDetails() {
        problem(post("/v1/bonds/price", "{\"terms\":" + BOND.replace("\"frequency\":2", "\"frequency\":3")
                + ",\"settlementDate\":\"2026-12-07\",\"yield\":0.07}"), 422, "INVALID_TERMS");
        problem(post("/v1/bonds/price", "{\"terms\":" + BOND.replace("\"maturityDate\":\"2034-01-15\"", "\"maturityDate\":\"2034-01-15\",\"firstCouponDate\":\"2024-03-03\"")
                + ",\"settlementDate\":\"2026-12-07\",\"yield\":0.07}"), 422, "INVALID_SCHEDULE");
        problem(post("/v1/bonds/yield", "{\"terms\":" + BOND + ",\"settlementDate\":\"2026-12-07\",\"cleanPrice\":-1}"), 422, "NO_YIELD_SOLUTION");
        ResponseEntity<JsonNode> v = post("/v1/bonds/price", "{\"terms\":" + BOND + "}");
        problem(v, 400, "VALIDATION_FAILED");
        assertThat(v.getBody().get("violations").size()).isGreaterThanOrEqualTo(2);
        problem(post("/v1/bonds/yield", "{\"terms\":" + BOND + ",\"settlementDate\":\"2026-12-07\"}"), 400, "VALIDATION_FAILED");
        problem(post("/v1/bonds/price", "{not json"), 400, "VALIDATION_FAILED");
        problem(http.getForEntity("/v1/valuations/" + UUID.randomUUID(), JsonNode.class), 404, "NOT_FOUND");
        problem(http.getForEntity("/v1/curves/cv-nope", JsonNode.class), 404, "NOT_FOUND");
    }

    @Test
    void dashboardSummaryAndStaticPageAreServed() {
        JsonNode d = http.getForEntity("/v1/dashboard/summary?asOf=2026-12-05", JsonNode.class).getBody();
        assertThat(d.get("holdings").size()).isEqualTo(8);
        assertThat(d.get("performance").size()).isEqualTo(53);
        assertThat(d.get("kpis").get("marketValue").asDouble()).isPositive();
        assertThat(d.get("warnings").size()).isZero();
        post("/v1/bonds/price", "{\"terms\":" + BOND + ",\"settlementDate\":\"2026-12-07\",\"yield\":0.07}");
        JsonNode again = http.getForEntity("/v1/dashboard/summary?asOf=2026-12-05", JsonNode.class).getBody();
        assertThat(again.get("recentValuations").size()).isPositive();
        assertThat(again.get("recentValuations").get(0).get("bondId").asText()).isNotBlank();
        String html = http.getForObject("/", String.class);
        assertThat(html).contains("Portfolio Overview").contains("js/dashboard.js");
        assertThat(http.getForEntity("/js/dashboard.js", String.class).getStatusCode().value()).isEqualTo(200);
    }

    @Test
    void dashboardScenarioAnalysisReconcilesAndIsDocumented() {
        JsonNode scenarios = http.getForEntity("/v1/dashboard/scenarios?asOf=2026-12-05", JsonNode.class).getBody();
        assertThat(scenarios.get("scenarios").size()).isEqualTo(7);
        assertThat(scenarios.get("scenarios").get(3).get("shockBp").asInt()).isZero();
        assertThat(scenarios.get("scenarios").get(3).get("pnl").asDouble()).isCloseTo(0.0,
                org.assertj.core.data.Offset.offset(0.02));
        assertThat(scenarios.get("scenarios").get(3).get("holdings").size()).isEqualTo(8);
        assertThat(scenarios.get("methodology").asText()).contains("parallel discount-yield");
        JsonNode paths = http.getForEntity("/v3/api-docs", JsonNode.class).getBody().get("paths");
        assertThat(paths.has("/v1/dashboard/scenarios")).isTrue();
    }

    @Test
    void actuatorAndOpenApiAreUp() {
        assertThat(http.getForEntity("/actuator/health", JsonNode.class).getBody().get("status").asText()).isEqualTo("UP");
        assertThat(http.getForEntity("/v3/api-docs", JsonNode.class).getBody().get("paths").has("/v1/bonds/price")).isTrue();
    }
}
