package com.yubiquant.api;

import com.yubiquant.application.CalendarRegistry;
import com.yubiquant.application.PlatformRegistryService;
import com.yubiquant.application.marketdata.MarketDataFeedService;
import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.error.ErrorCode;
import com.yubiquant.engine.instrument.InstrumentMaster;
import com.yubiquant.engine.lifecycle.LifecycleRequest;
import com.yubiquant.engine.lifecycle.LifecycleResult;
import com.yubiquant.engine.lifecycle.LifecycleSimulator;
import com.yubiquant.engine.lifecycle.ReinvestmentAssumption;
import com.yubiquant.engine.lifecycle.TaxProfile;
import com.yubiquant.engine.lifecycle.TransactionCosts;
import com.yubiquant.engine.pricing.Compounding;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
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
@RequestMapping("/api/v1/lifecycle")
public class LifecycleApiController {

    private final PlatformRegistryService registry;
    private final MarketDataFeedService marketData;
    private final CalendarRegistry calendars;

    public LifecycleApiController(PlatformRegistryService registry,
                                  MarketDataFeedService marketData,
                                  CalendarRegistry calendars) {
        this.registry = registry;
        this.marketData = marketData;
        this.calendars = calendars;
    }

    public record SimulateLifecycleApiRequest(
            @NotBlank String instrumentId,
            @NotNull LocalDate purchaseDate,
            @NotNull @Positive BigDecimal faceValuePurchased,
            Double entryYield,
            Double entryCleanPricePer100,
            LocalDate exitDate,
            LifecycleRequest.ExitMode exitMode,
            Double exitYield,
            Double exitSpreadShiftBps,
            Double manualExitCleanPricePer100,
            Double reinvestmentRate,
            Boolean applyInstitutionalCosts,
            TaxProfile taxProfile
    ) {}

    public record LifecycleRunResponse(String simulationId, LifecycleResult result) {}

    @Operation(summary = "Simulate complete bond investment lifecycle including entry, coupons, reinvestment, exit, tax, and XIRR")
    @PostMapping("/simulate")
    public LifecycleRunResponse simulate(@Valid @RequestBody SimulateLifecycleApiRequest req) {
        InstrumentMaster inst = registry.getInstrument(req.instrumentId())
                .orElseThrow(() -> new EngineException(ErrorCode.NOT_FOUND, "Instrument not found: " + req.instrumentId()));

        Double entryY = req.entryYield();
        if (entryY == null && req.entryCleanPricePer100() == null) {
            entryY = marketData.getQuote(inst.instrumentId())
                    .map(q -> q.yieldRate().doubleValue())
                    .orElse(inst.terms().couponRate());
        }

        TransactionCosts costs = Boolean.TRUE.equals(req.applyInstitutionalCosts())
                ? TransactionCosts.standardIndianInstitutional()
                : TransactionCosts.zero();
        ReinvestmentAssumption reinv = req.reinvestmentRate() != null && req.reinvestmentRate() > 0
                ? ReinvestmentAssumption.atRate(req.reinvestmentRate())
                : ReinvestmentAssumption.none();

        LifecycleRequest engineReq = new LifecycleRequest(
                inst, req.purchaseDate(), req.faceValuePurchased(),
                entryY, req.entryCleanPricePer100(),
                req.exitDate(), req.exitMode(), req.exitYield(), null,
                req.exitSpreadShiftBps(), req.manualExitCleanPricePer100(),
                Compounding.PERIODIC, costs, costs, reinv, req.taxProfile());

        LifecycleResult result = LifecycleSimulator.simulate(engineReq, calendars.get(inst.terms().calendar()));
        String id = registry.saveLifecycleRun(result);
        return new LifecycleRunResponse(id, result);
    }

    @GetMapping("/{id}")
    public LifecycleResult get(@PathVariable String id) {
        return registry.getLifecycleRun(id)
                .orElseThrow(() -> new EngineException(ErrorCode.NOT_FOUND, "Lifecycle simulation not found: " + id));
    }

    @GetMapping("/{id}/cashflows")
    public List<LifecycleResult.LifecycleEvent> cashflows(@PathVariable String id) {
        return get(id).timeline();
    }

    @GetMapping("/{id}/returns")
    public LifecycleResult.ReturnDecomposition returns(@PathVariable String id) {
        return get(id).returns();
    }
}
