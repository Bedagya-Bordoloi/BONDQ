package com.yubiquant.api;

import com.yubiquant.application.ValuationService;
import com.yubiquant.application.model.Requests.CashflowRequest;
import com.yubiquant.application.model.Requests.CurvePriceRequest;
import com.yubiquant.application.model.Requests.PriceRequest;
import com.yubiquant.application.model.Requests.RiskRequest;
import com.yubiquant.application.model.Requests.YieldRequest;
import com.yubiquant.application.model.Responses.CashflowResponse;
import com.yubiquant.application.model.Responses.CurvePriceResponse;
import com.yubiquant.application.model.Responses.PriceResponse;
import com.yubiquant.application.model.Responses.RiskResponse;
import com.yubiquant.application.model.Responses.YieldResponse;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/v1/bonds")
public class BondController {
    private final ValuationService valuations;

    public BondController(ValuationService valuations) {
        this.valuations = valuations;
    }

    @Operation(summary = "Cash-flow schedule for a term sheet")
    @PostMapping("/cashflows")
    public CashflowResponse cashflows(@Valid @RequestBody CashflowRequest r) {
        return valuations.cashflows(r);
    }

    @Operation(summary = "Clean, dirty and accrued from a yield; returns the audit valuationId")
    @PostMapping("/price")
    public PriceResponse price(@Valid @RequestBody PriceRequest r) {
        return valuations.price(r);
    }

    @Operation(summary = "Yield to maturity from a clean or dirty price")
    @PostMapping("/yield")
    public YieldResponse yield(@Valid @RequestBody YieldRequest r) {
        return valuations.yield(r);
    }

    @Operation(summary = "Durations, convexity, DV01, shock table and yield elasticity of price")
    @PostMapping("/risk")
    public RiskResponse risk(@Valid @RequestBody RiskRequest r) {
        return valuations.risk(r);
    }

    @Operation(summary = "Price off a stored curve snapshot; Z-spread when a market dirty price is supplied")
    @PostMapping("/price-from-curve")
    public CurvePriceResponse priceFromCurve(@Valid @RequestBody CurvePriceRequest r) {
        return valuations.priceFromCurve(r);
    }
}
