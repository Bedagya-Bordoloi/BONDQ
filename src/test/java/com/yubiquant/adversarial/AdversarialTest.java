package com.yubiquant.adversarial;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.yubiquant.TestSupport;
import com.yubiquant.application.Canonicaliser;
import com.yubiquant.engine.cashflow.CashFlow;
import com.yubiquant.engine.cashflow.CashFlowGenerator;
import com.yubiquant.engine.curve.CurvePoint;
import com.yubiquant.engine.curve.CurveSnapshot;
import com.yubiquant.engine.demand.DemandRow;
import com.yubiquant.engine.demand.ElasticityEstimator;
import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.instrument.Bond;
import com.yubiquant.engine.instrument.BondTerms;
import com.yubiquant.engine.pricing.Compounding;
import com.yubiquant.engine.pricing.PriceFromYield;
import com.yubiquant.engine.pricing.PriceResult;
import com.yubiquant.engine.pricing.PricingContext;
import com.yubiquant.engine.validation.ValuationCase;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.IOException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

/** Hand-written nasty cases from tests/adversarial/adversarial_bonds.json; each must succeed or fail with its exact ErrorCode. */
class AdversarialTest {
    private static final ObjectMapper MAPPER = new Canonicaliser().mapper();

    static Stream<JsonNode> cases() throws IOException {
        JsonNode root = MAPPER.readTree(TestSupport.repoRoot().resolve("tests/adversarial/adversarial_bonds.json").toFile());
        List<JsonNode> list = new ArrayList<>();
        root.forEach(list::add);
        assertThat(list).hasSizeGreaterThanOrEqualTo(15);
        return list.stream();
    }

    @ParameterizedTest(name = "{index}: {0}")
    @MethodSource("cases")
    void behavesAsSpecified(JsonNode c) throws IOException {
        String expect = c.get("expect").asText();
        String outcome;
        try {
            outcome = switch (c.get("kind").asText()) {
                case "bond" -> bond(c);
                case "curve" -> curve(c);
                case "orderbook" -> orderBook(c);
                default -> throw new IllegalArgumentException("unknown kind");
            };
        } catch (EngineException e) {
            outcome = e.code().name();
        }
        assertThat(outcome).as(c.get("name").asText()).isEqualTo(expect);
    }

    private String bond(JsonNode c) throws IOException {
        BondTerms t = MAPPER.treeToValue(c.get("terms"), BondTerms.class);
        LocalDate settle = LocalDate.parse(c.get("settlement").asText());
        PricingContext ctx = TestSupport.checks().context(new ValuationCase(t, settle, c.get("yield").asDouble()));
        PriceResult p = PriceFromYield.price(ctx, c.get("yield").asDouble(), Compounding.PERIODIC, null);
        assertThat(p.dirty().compareTo(p.clean().add(p.accrued()))).isZero();
        if (c.has("expectAccrued")) {
            assertThat(p.accrued()).as("accrued").isEqualByComparingTo(c.get("expectAccrued").asText());
        }
        if (c.has("expectFinalPayment")) {
            List<CashFlow> flows = CashFlowGenerator.generate(Bond.of(t), TestSupport.CALENDARS.get(t.calendar()));
            assertThat(flows.get(flows.size() - 1).paymentDate()).isEqualTo(LocalDate.parse(c.get("expectFinalPayment").asText()));
        }
        return "OK";
    }

    private String curve(JsonNode c) throws IOException {
        List<CurvePoint> pts = new ArrayList<>();
        for (JsonNode p : c.get("points")) pts.add(MAPPER.treeToValue(p, CurvePoint.class));
        CurveSnapshot.create(LocalDate.parse(c.get("asOf").asText()), "adv", pts, Compounding.CONTINUOUS);
        return "OK";
    }

    private String orderBook(JsonNode c) throws IOException {
        List<DemandRow> rows = new ArrayList<>();
        for (JsonNode r : c.get("rows")) rows.add(MAPPER.treeToValue(r, DemandRow.class));
        ElasticityEstimator.fit(rows, ElasticityEstimator.DEFAULT_MIN_R_SQUARED);
        fail("order book should have been rejected");
        return "OK";
    }
}
