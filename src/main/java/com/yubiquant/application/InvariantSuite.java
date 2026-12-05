package com.yubiquant.application;

import com.yubiquant.application.model.Requests.PriceRequest;
import com.yubiquant.application.model.Responses.BatchResponse;
import com.yubiquant.application.model.Responses.PriceResponse;
import com.yubiquant.engine.curve.CurveSnapshot;
import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.validation.InvariantChecks;
import com.yubiquant.engine.validation.ValidationResult;
import com.yubiquant.engine.validation.ValuationCase;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** All 20 invariants: the 17 engine checks plus I14 (thread-count determinism), I15 (replay), I20 (order). */
@Service
public class InvariantSuite {
    public static final int[] THREAD_COUNTS = {1, 4, 16, 64};

    private final CalendarRegistry calendars;
    private final BatchPricingService batch;
    private final ValuationService valuations;
    private final ReplayService replay;

    public InvariantSuite(CalendarRegistry calendars, BatchPricingService batch, ValuationService valuations, ReplayService replay) {
        this.calendars = calendars;
        this.batch = batch;
        this.valuations = valuations;
        this.replay = replay;
    }

    public record DeterminismReport(int bonds, Map<String, String> hashByThreads, boolean hashesEqual, boolean orderPreserved) {}

    public DeterminismReport determinism(List<ValuationCase> cases) {
        List<PriceRequest> items = DatasetLoader.toPriceRequests(cases);
        Map<String, String> hashes = new LinkedHashMap<>();
        boolean ordered = true;
        BatchResponse seq = batch.priceWithThreads(items, 0);
        hashes.put("sequential", seq.outputHash());
        for (int t : THREAD_COUNTS) {
            BatchResponse r = batch.priceWithThreads(items, t);
            hashes.put(t + " threads", r.outputHash());
            for (int i = 0; i < items.size(); i++) {
                if (r.results().get(i).index() != i || !items.get(i).terms().bondId().equals(r.results().get(i).bondId())) {
                    ordered = false;
                }
            }
        }
        boolean equal = hashes.values().stream().distinct().count() == 1;
        return new DeterminismReport(items.size(), hashes, equal, ordered);
    }

    public ValidationResult replaySample(List<ValuationCase> cases, int count) {
        int done = 0;
        for (ValuationCase c : cases) {
            if (done == count) break;
            PriceResponse p;
            try {
                p = valuations.price(new PriceRequest(c.terms(), c.settlement(), c.yield(), null));
            } catch (EngineException e) {
                continue;
            }
            done++;
            try {
                replay.replay(p.valuationId());
            } catch (ReplayService.ReplayMismatchException e) {
                return ValidationResult.fail("I15", done, "replay mismatch for " + p.valuationId());
            }
        }
        return ValidationResult.pass("I15", done);
    }

    public List<ValidationResult> run(List<ValuationCase> cases, List<ValuationCase> determinismCases, CurveSnapshot sampleCurve,
                                      List<InvariantChecks.DemandSample> demand, long seed) {
        List<ValidationResult> out = new ArrayList<>(new InvariantChecks(calendars::get)
                .runEngineSuite(cases, sampleCurve, demand, calendars.get("NSE"), seed));
        DeterminismReport d = determinism(determinismCases);
        out.add(d.hashesEqual() ? ValidationResult.pass("I14", d.bonds())
                : ValidationResult.fail("I14", d.bonds(), "hashes differ: " + d.hashByThreads()));
        out.add(replaySample(cases, 10));
        out.add(d.orderPreserved() ? ValidationResult.pass("I20", d.bonds()) : ValidationResult.fail("I20", d.bonds(), "order changed"));
        out.sort(Comparator.comparingInt(r -> Integer.parseInt(r.invariant().substring(1))));
        return out;
    }
}
