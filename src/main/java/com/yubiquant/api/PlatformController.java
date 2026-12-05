package com.yubiquant.api;

import com.yubiquant.application.AuditService;
import com.yubiquant.application.BatchPricingService;
import com.yubiquant.application.Canonicaliser;
import com.yubiquant.application.CurveService;
import com.yubiquant.application.DemandService;
import com.yubiquant.application.ReplayService;
import com.yubiquant.application.Valuation;
import com.yubiquant.application.model.Requests.BatchPriceRequest;
import com.yubiquant.application.model.Requests.CurveUploadRequest;
import com.yubiquant.application.model.Requests.DemandClearRequest;
import com.yubiquant.application.model.Requests.DemandFitRequest;
import com.yubiquant.application.model.Responses.BatchResponse;
import com.yubiquant.application.model.Responses.ClearResponse;
import com.yubiquant.application.model.Responses.CurveResponse;
import com.yubiquant.application.model.Responses.FitResponse;
import com.yubiquant.application.model.Responses.ReplayResponse;
import com.yubiquant.application.model.Responses.ValuationView;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.util.UUID;

/** Batch, curves, demand, and audit/replay endpoints. */
@RestController
@RequestMapping("/v1")
public class PlatformController {
    private final BatchPricingService batch;
    private final CurveService curves;
    private final DemandService demand;
    private final AuditService audit;
    private final ReplayService replay;
    private final Canonicaliser canon;

    public PlatformController(BatchPricingService batch, CurveService curves, DemandService demand, AuditService audit,
                              ReplayService replay, Canonicaliser canon) {
        this.batch = batch;
        this.curves = curves;
        this.demand = demand;
        this.audit = audit;
        this.replay = replay;
        this.canon = canon;
    }

    @Operation(summary = "Price up to 10,000 items synchronously; results in input order with a batch output hash")
    @PostMapping("/batch/price")
    public BatchResponse batchPrice(@Valid @RequestBody BatchPriceRequest r) {
        return batch.price(r);
    }

    @Operation(summary = "Upload a curve snapshot; identical content returns the same versionId")
    @PostMapping("/curves")
    public CurveResponse uploadCurve(@Valid @RequestBody CurveUploadRequest r) {
        return curves.upload(r);
    }

    @GetMapping("/curves/{versionId}")
    public CurveResponse getCurve(@PathVariable String versionId) {
        return curves.get(versionId);
    }

    @Operation(summary = "Fit ln Q = a - e ln P (constant-elasticity demand)")
    @PostMapping("/demand/fit")
    public FitResponse fit(@Valid @RequestBody DemandFitRequest r) {
        return demand.fit(r);
    }

    @Operation(summary = "Clearing price for a supply, proceeds-maximising price, implied yield and par coupon")
    @PostMapping("/demand/clear")
    public ClearResponse clear(@Valid @RequestBody DemandClearRequest r) {
        return demand.clear(r);
    }

    @GetMapping("/valuations/{id}")
    public ValuationView valuation(@PathVariable UUID id) {
        Valuation v = audit.get(id);
        return new ValuationView(v.id(), v.createdAt(), v.engineVersion(), v.kind(), v.termsHash(), v.curveVersionId(),
                v.settlementDate(), v.inputHash(), v.outputHash(), canon.tree(v.inputCanonicalJson()),
                canon.tree(v.outputCanonicalJson()), canon.tree(v.traceJson()));
    }

    @Operation(summary = "Recompute from the stored canonical input; 409 REPLAY_MISMATCH if the output hash differs")
    @PostMapping("/valuations/{id}/replay")
    public ReplayResponse replay(@PathVariable UUID id) {
        return replay.replay(id);
    }
}
