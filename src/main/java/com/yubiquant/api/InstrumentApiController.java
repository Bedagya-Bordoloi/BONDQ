package com.yubiquant.api;

import com.yubiquant.application.CalendarRegistry;
import com.yubiquant.application.PlatformRegistryService;
import com.yubiquant.engine.cashflow.CashFlow;
import com.yubiquant.engine.cashflow.CashFlowGenerator;
import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.error.ErrorCode;
import com.yubiquant.engine.instrument.Bond;
import com.yubiquant.engine.instrument.InstrumentMaster;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.util.List;

@RestController
@RequestMapping("/api/v1/instruments")
public class InstrumentApiController {

    private final PlatformRegistryService registry;
    private final CalendarRegistry calendars;

    public InstrumentApiController(PlatformRegistryService registry, CalendarRegistry calendars) {
        this.registry = registry;
        this.calendars = calendars;
    }

    @Operation(summary = "List registered fixed-income instruments with optional rating/sector/search filters")
    @GetMapping
    public List<InstrumentMaster> list(
            @RequestParam(required = false) String rating,
            @RequestParam(required = false) String sector,
            @RequestParam(required = false) String q) {
        return registry.listInstruments().stream()
                .filter(i -> rating == null || rating.isBlank() || i.creditRating().equalsIgnoreCase(rating))
                .filter(i -> sector == null || sector.isBlank() || i.sector().equalsIgnoreCase(sector))
                .filter(i -> q == null || q.isBlank()
                        || i.instrumentId().toLowerCase().contains(q.toLowerCase())
                        || i.bondName().toLowerCase().contains(q.toLowerCase())
                        || i.issuerName().toLowerCase().contains(q.toLowerCase()))
                .toList();
    }

    @Operation(summary = "Retrieve an instrument master definition by ID")
    @GetMapping("/{id}")
    public InstrumentMaster get(@PathVariable String id) {
        return registry.getInstrument(id)
                .orElseThrow(() -> new EngineException(ErrorCode.NOT_FOUND, "Instrument not found: " + id));
    }

    @Operation(summary = "Register or update an instrument master record")
    @PostMapping
    public InstrumentMaster create(@Valid @RequestBody InstrumentMaster instrument) {
        Bond.of(instrument.terms()); // validate terms
        return registry.saveInstrument(instrument);
    }

    @Operation(summary = "Generate contractual cashflows for an instrument")
    @GetMapping("/{id}/cashflows")
    public List<CashFlow> cashflows(@PathVariable String id) {
        InstrumentMaster inst = get(id);
        Bond bond = Bond.of(inst.terms());
        return CashFlowGenerator.generate(bond, calendars.get(inst.terms().calendar()));
    }
}
