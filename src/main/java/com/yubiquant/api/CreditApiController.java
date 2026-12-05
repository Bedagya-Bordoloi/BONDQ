package com.yubiquant.api;

import com.yubiquant.application.CalendarRegistry;
import com.yubiquant.application.PlatformRegistryService;
import com.yubiquant.application.marketdata.MarketDataFeedService;
import com.yubiquant.engine.credit.CreditRating;
import com.yubiquant.engine.credit.CreditRiskCalculator;
import com.yubiquant.engine.credit.CreditSpreadCurve;
import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.error.ErrorCode;
import com.yubiquant.engine.instrument.InstrumentMaster;
import com.yubiquant.engine.marketdata.DataQualityStatus;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Positive;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/v1/credit")
public class CreditApiController {

    private final PlatformRegistryService registry;
    private final MarketDataFeedService marketData;
    private final CalendarRegistry calendars;

    public CreditApiController(PlatformRegistryService registry,
                               MarketDataFeedService marketData,
                               CalendarRegistry calendars) {
        this.registry = registry;
        this.marketData = marketData;
        this.calendars = calendars;
    }

    public record CreditAnalyzeRequest(
            @NotBlank String instrumentId,
            LocalDate asOf,
            @Positive BigDecimal holdingFaceValue,
            Double riskFreeYield,
            Double spreadBpsOverride,
            Double recoveryRateOverride
    ) {}

    public record CreditStressRequest(
            @NotBlank String instrumentId,
            LocalDate asOf,
            @Positive BigDecimal holdingFaceValue,
            double spreadShockBps,
            Double stressedRecoveryRate
    ) {}

    public record CreditStressResponse(
            CreditRiskCalculator.BondCreditAnalysis base,
            CreditRiskCalculator.BondCreditAnalysis stressed,
            BigDecimal eclDelta,
            BigDecimal valueDeltaPer100
    ) {}

    @Operation(summary = "Analyze spread duration, CS01, hazard rate, survival probability, and ECL for a bond")
    @PostMapping("/analyze")
    public CreditRiskCalculator.BondCreditAnalysis analyze(@Valid @RequestBody CreditAnalyzeRequest req) {
        InstrumentMaster inst = registry.getInstrument(req.instrumentId())
                .orElseThrow(() -> new EngineException(ErrorCode.NOT_FOUND, "Instrument not found: " + req.instrumentId()));
        LocalDate asOf = req.asOf() == null ? LocalDate.now() : req.asOf();
        var quoteOpt = marketData.getQuote(inst.instrumentId());

        CreditRating rating = CreditRating.fromString(inst.creditRating());
        double spreadBps = req.spreadBpsOverride() != null
                ? req.spreadBpsOverride()
                : quoteOpt.map(q -> q.creditSpreadBps().doubleValue())
                        .orElse(CreditRating.defaultSpreadBps(rating));
        double rfYield = req.riskFreeYield() != null
                ? req.riskFreeYield()
                : quoteOpt.map(q -> Math.max(0.0, q.yieldRate().doubleValue() - spreadBps / 10_000.0))
                        .orElse(0.070);
        double rec = req.recoveryRateOverride() != null
                ? req.recoveryRateOverride()
                : CreditRating.defaultRecoveryRate(rating);
        DataQualityStatus status = quoteOpt.map(q -> q.provenance().qualityStatus()).orElse(DataQualityStatus.FALLBACK);

        CreditSpreadCurve curve = CreditSpreadCurve.flat(
                inst.instrumentId() + "-SPREAD", inst.issuerId(), inst.sector(),
                rating, spreadBps, "MARKET_DATA_SERVICE", status);

        return CreditRiskCalculator.analyze(
                inst, asOf, rfYield, curve, rec, req.holdingFaceValue(), calendars.get(inst.terms().calendar()));
    }

    @Operation(summary = "Stress credit spread and recovery rate for a bond")
    @PostMapping("/stress")
    public CreditStressResponse stress(@Valid @RequestBody CreditStressRequest req) {
        var base = analyze(new CreditAnalyzeRequest(req.instrumentId(), req.asOf(), req.holdingFaceValue(), null, null, null));
        double stressedSpread = Math.max(0.0, base.spreadBps() + req.spreadShockBps());
        double stressedRec = req.stressedRecoveryRate() != null ? req.stressedRecoveryRate() : base.recoveryRate();
        var stressed = analyze(new CreditAnalyzeRequest(
                req.instrumentId(), req.asOf(), req.holdingFaceValue(), null, stressedSpread, stressedRec));
        return new CreditStressResponse(
                base, stressed,
                stressed.expectedCreditLoss().subtract(base.expectedCreditLoss()),
                stressed.creditAdjustedDirtyPer100().subtract(base.creditAdjustedDirtyPer100()));
    }

    @Operation(summary = "List all registered instruments for an issuer with credit metadata")
    @GetMapping("/issuers/{id}")
    public List<InstrumentMaster> issuerInstruments(@PathVariable String id) {
        return registry.listInstruments().stream()
                .filter(i -> i.issuerId().equalsIgnoreCase(id))
                .toList();
    }
}
