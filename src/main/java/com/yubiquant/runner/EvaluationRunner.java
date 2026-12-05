package com.yubiquant.runner;

import com.yubiquant.application.AuditService;
import com.yubiquant.application.BatchPricingService;
import com.yubiquant.application.CalendarRegistry;
import com.yubiquant.application.CurveService;
import com.yubiquant.application.DatasetLoader;
import com.yubiquant.application.DemandService;
import com.yubiquant.application.InvariantSuite;
import com.yubiquant.application.ReplayService;
import com.yubiquant.application.ValuationService;
import com.yubiquant.application.BondqProperties;
import com.yubiquant.application.model.Requests.BatchPriceRequest;
import com.yubiquant.application.model.Requests.CurvePriceRequest;
import com.yubiquant.application.model.Requests.CurveUploadRequest;
import com.yubiquant.application.model.Requests.DemandClearRequest;
import com.yubiquant.application.model.Requests.DemandFitRequest;
import com.yubiquant.application.model.Requests.RiskRequest;
import com.yubiquant.application.model.Responses.BatchItemResult;
import com.yubiquant.application.model.Responses.BatchResponse;
import com.yubiquant.application.model.Responses.ClearResponse;
import com.yubiquant.application.model.Responses.CurveResponse;
import com.yubiquant.application.model.Responses.FitResponse;
import com.yubiquant.application.model.Responses.PriceResponse;
import com.yubiquant.datagen.OrderBookGenerator;
import com.yubiquant.datagen.SyntheticBondGenerator;
import com.yubiquant.engine.EngineInfo;
import com.yubiquant.engine.curve.CurveSnapshot;
import com.yubiquant.engine.curve.CurveStatus;
import com.yubiquant.engine.daycount.DayCountConvention;
import com.yubiquant.engine.demand.ElasticityFit;
import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.instrument.BondTerms;
import com.yubiquant.engine.validation.InvariantChecks;
import com.yubiquant.engine.validation.ValidationResult;
import com.yubiquant.engine.validation.ValuationCase;
import com.yubiquant.parity.ParityRunner;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.stereotype.Component;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TreeMap;
import java.util.UUID;
import java.util.stream.Collectors;

/**
 * `make run`: loads datasets/, exercises every subsystem through the same services the API uses, prints the
 * summary block and exits 0, or 1 naming the failing checks. Enabled by --yubiquant.evaluation=true.
 */
@Component
@ConditionalOnProperty(name = "yubiquant.evaluation", havingValue = "true")
public class EvaluationRunner implements ApplicationRunner {
    private static final LocalDate EVAL_DATE = LocalDate.of(2026, 12, 7);

    private final BondqProperties props;
    private final DatasetLoader loader;
    private final BatchPricingService batch;
    private final ValuationService valuations;
    private final CurveService curves;
    private final DemandService demand;
    private final InvariantSuite invariants;
    private final ReplayService replay;
    private final AuditService audit;
    private final CalendarRegistry calendars;
    private final ConfigurableApplicationContext context;

    public EvaluationRunner(BondqProperties props, DatasetLoader loader, BatchPricingService batch, ValuationService valuations,
                            CurveService curves, DemandService demand, InvariantSuite invariants, ReplayService replay,
                            AuditService audit, CalendarRegistry calendars, ConfigurableApplicationContext context) {
        this.props = props;
        this.loader = loader;
        this.batch = batch;
        this.valuations = valuations;
        this.curves = curves;
        this.demand = demand;
        this.invariants = invariants;
        this.replay = replay;
        this.audit = audit;
        this.calendars = calendars;
        this.context = context;
    }

    @Override
    public void run(ApplicationArguments args) {
        int code;
        try {
            code = evaluate();
        } catch (RuntimeException e) {
            System.out.println("EVALUATION FAILED: " + e);
            code = 1;
        }
        final int exit = code;
        System.exit(SpringApplication.exit(context, () -> exit));
    }

    int evaluate() throws RuntimeException {
        long t0 = System.nanoTime();
        List<String> failures = new ArrayList<>();
        Path root = Path.of(props.repoRoot());
        Path data = root.resolve(props.datasetsDir());
        List<String> out = new ArrayList<>();
        out.add(String.format(Locale.ROOT, "BONDQ %s | Java %s | cores %d", EngineInfo.ENGINE_VERSION,
                System.getProperty("java.version"), Runtime.getRuntime().availableProcessors()));

        // 1. batch price the 200 sample bonds (audited)
        List<ValuationCase> sample = loader.cases(data.resolve("sample_bonds.json"));
        BatchResponse br = batch.price(new BatchPriceRequest(DatasetLoader.toPriceRequests(sample)));
        Map<String, Long> errors = br.results().stream().filter(r -> r.errorCode() != null)
                .collect(Collectors.groupingBy(BatchItemResult::errorCode, TreeMap::new, Collectors.counting()));
        String errText = errors.entrySet().stream().map(e -> e.getKey() + " x" + e.getValue()).collect(Collectors.joining(", "));
        out.add(String.format(Locale.ROOT, "Bonds priced: %d (ok %d, typed errors %d%s)", br.count(), br.succeeded(), br.failed(),
                errors.isEmpty() ? "" : ": " + errText));
        double throughput = br.count() / Math.max(1e-3, br.elapsedMillis() / 1000.0);

        // 2. risk on 20
        List<UUID> riskIds = new ArrayList<>();
        for (BatchItemResult r : br.results()) {
            if (riskIds.size() == 20) break;
            if (r.result() == null) continue;
            ValuationCase c = sample.get(r.index());
            riskIds.add(valuations.risk(new RiskRequest(c.terms(), c.settlement(), c.yield(), null, null)).valuationId());
        }

        // 3. curves: upload the sample snapshots, price two bonds off the first ACTIVE one
        List<CurveResponse> uploaded = loader.curves(data.resolve("sample_curves.json")).stream().map(curves::upload).toList();
        CurveResponse active = uploaded.stream().filter(c -> c.status() == CurveStatus.ACTIVE).findFirst().orElseThrow();
        long rejected = uploaded.stream().filter(c -> c.status() == CurveStatus.REJECTED).count();
        BondTerms tenYear = BondTerms.fixed("EVAL-10Y", 0.0725, 2, EVAL_DATE, EVAL_DATE.plusYears(10), DayCountConvention.THIRTY_360_US);
        valuations.priceFromCurve(new CurvePriceRequest(tenYear, EVAL_DATE, active.versionId(), null, null, null, false));
        valuations.priceFromCurve(new CurvePriceRequest(tenYear, EVAL_DATE, active.versionId(), new java.math.BigDecimal("98.5"),
                null, null, false));
        try {
            valuations.priceFromCurve(new CurvePriceRequest(tenYear, EVAL_DATE,
                    uploaded.stream().filter(c -> c.status() == CurveStatus.REJECTED).findFirst().orElseThrow().versionId(),
                    null, null, null, false));
            failures.add("I13 (rejected curve priced)");
        } catch (EngineException expected) {
            // STALE_SNAPSHOT, as required
        }

        // 4. invariants (20) over generated out-of-sample bonds; determinism at 2,000 bonds
        List<ValuationCase> generated = new SyntheticBondGenerator(props.seed()).generate(1000);
        List<ValuationCase> detCases = new SyntheticBondGenerator(props.seed() + 1).generate(2000);
        CurveUploadRequest first = loader.curves(data.resolve("sample_curves.json")).get(0);
        CurveSnapshot sampleCurve = CurveSnapshot.create(first.asOf(), first.source(), first.points(), first.compounding());
        List<InvariantChecks.DemandSample> books = new OrderBookGenerator(props.seed(), 0.02).generate(20);
        List<ValidationResult> inv = invariants.run(generated, detCases, sampleCurve, books, props.seed());
        long passed = inv.stream().filter(ValidationResult::passed).count();
        out.add("Invariants: " + passed + "/" + inv.size() + " pass");
        inv.stream().filter(r -> !r.passed()).forEach(r -> {
            out.add("  FAILED " + r.invariant() + ": " + r.detail());
            failures.add(r.invariant());
        });

        // 5. parity
        Path csv = root.resolve("tests/parity/quantlib_reference.csv");
        if (Files.exists(csv)) {
            try {
                ParityRunner.Result pr = ParityRunner.run(csv, root.resolve("tests/parity/parity_bonds.json"), new InvariantChecks(calendars::get));
                out.add("Parity: " + pr.passed() + "/" + pr.total() + " within tolerance"
                        + (pr.knownDifferences() > 0 ? " (" + pr.knownDifferences() + " known differences)" : ""));
                if (pr.unexpected() > 0) failures.add("parity");
            } catch (java.io.IOException e) {
                out.add("Parity: unreadable reference CSV (" + e.getMessage() + ")");
                failures.add("parity");
            }
        } else {
            out.add("Parity: reference CSV missing");
        }

        // 6. determinism summary (computed inside the invariant suite, repeated here for the report line)
        InvariantSuite.DeterminismReport det = invariants.determinism(detCases);
        out.add("Determinism: " + det.bonds() + " bonds, hashes equal across sequential/1/4/16/64 threads: "
                + (det.hashesEqual() && det.orderPreserved() ? "PASS" : "FAIL"));
        if (!det.hashesEqual() || !det.orderPreserved()) failures.add("determinism");
        out.add(String.format(Locale.ROOT, "Batch throughput: %.0f bonds/s (single run, not a benchmark)", throughput));

        // 7. demand
        FitResponse fit = demand.fit(new DemandFitRequest(loader.orderBook(data.resolve("sample_orderbook.csv")), null));
        ElasticityFit ef = new ElasticityFit(fit.elasticity().doubleValue(), fit.intercept().doubleValue(),
                fit.rSquared().doubleValue(), fit.standardError().doubleValue(), fit.n(), fit.arcElasticity().doubleValue());
        double supply = Math.round(ef.quantityAt(OrderBookGenerator.P0) * 0.8);
        BondTerms template = BondTerms.fixed("TEMPLATE-5Y", 0.07, 2, EVAL_DATE, EVAL_DATE.plusYears(5), DayCountConvention.THIRTY_360_US);
        ClearResponse cr = demand.clear(new DemandClearRequest(ef, supply, null, template, EVAL_DATE, null));
        out.add(String.format(Locale.ROOT, "Demand fit: e=%s R2=%s, clearing price for S=%.0f: %s, implied yield %s, implied par coupon %s",
                fit.elasticity().toPlainString(), fit.rSquared().toPlainString(), supply, cr.clearingPrice().toPlainString(),
                cr.impliedYield().toPlainString(), cr.impliedParCoupon().toPlainString()));
        out.add("Curves: " + uploaded.size() + " uploaded (" + rejected + " REJECTED by sanity checks, never priced)");

        // 8. audit + replay sample
        int matched = 0;
        List<UUID> replayIds = new ArrayList<>(riskIds.subList(0, Math.min(5, riskIds.size())));
        br.results().stream().filter(r -> r.result() != null).limit(10 - replayIds.size())
                .map(BatchItemResult::result).map(PriceResponse::valuationId).forEach(replayIds::add);
        for (UUID id : replayIds) {
            if (replay.replay(id).match()) matched++;
        }
        out.add("Audit records: " + audit.count() + ", replay sample " + matched + "/" + replayIds.size() + " match");
        if (matched != replayIds.size()) failures.add("replay");

        out.add(String.format(Locale.ROOT, "Total wall time: %.1f s", (System.nanoTime() - t0) / 1e9));
        System.out.println("==================================================================");
        out.forEach(System.out::println);
        System.out.println("==================================================================");
        if (!failures.isEmpty()) {
            System.out.println("FAILING CHECKS: " + String.join(", ", failures));
            return 1;
        }
        return 0;
    }
}
