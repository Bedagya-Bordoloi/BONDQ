package com.yubiquant.api;

import com.yubiquant.application.CurveService;
import com.yubiquant.application.marketdata.AutomatedIngestionOrchestrator;
import com.yubiquant.application.marketdata.CanonicalMarketDataService;
import com.yubiquant.application.marketdata.GsecYieldCurveBuilder;
import com.yubiquant.application.marketdata.MarketDataFeedService;
import com.yubiquant.application.marketdata.eod.NseCorporateBondCsvParser;
import com.yubiquant.application.model.Requests.CurveUploadRequest;
import com.yubiquant.application.model.Responses.CurveResponse;
import com.yubiquant.engine.calendar.WeekendOnlyCalendar;
import com.yubiquant.engine.cashflow.CashFlowGenerator;
import com.yubiquant.engine.daycount.DayCountConvention;
import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.error.ErrorCode;
import com.yubiquant.engine.instrument.Bond;
import com.yubiquant.engine.instrument.BondTerms;
import com.yubiquant.engine.marketdata.CanonicalMarketObservation;
import com.yubiquant.engine.marketdata.DataQualityStatus;
import com.yubiquant.engine.marketdata.MarketInstrument;
import com.yubiquant.engine.marketdata.MarketQuote;
import com.yubiquant.engine.marketdata.SourceSelectionPolicy;
import com.yubiquant.engine.pricing.Compounding;
import com.yubiquant.engine.pricing.PriceFromYield;
import com.yubiquant.engine.pricing.PriceResult;
import com.yubiquant.engine.pricing.PricingContext;
import com.yubiquant.engine.pricing.YieldSolver;
import com.yubiquant.engine.trace.CalculationTrace;
import io.swagger.v3.oas.annotations.Operation;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
public class MarketDataApiController {

    private final MarketDataFeedService feed;
    private final CanonicalMarketDataService canonical;
    private final CurveService curves;
    private final AutomatedIngestionOrchestrator orchestrator;
    private final GsecYieldCurveBuilder gsecCurveBuilder;

    public MarketDataApiController(MarketDataFeedService feed,
                                   CanonicalMarketDataService canonical,
                                   CurveService curves,
                                   AutomatedIngestionOrchestrator orchestrator,
                                   GsecYieldCurveBuilder gsecCurveBuilder) {
        this.feed = feed;
        this.canonical = canonical;
        this.curves = curves;
        this.orchestrator = orchestrator;
        this.gsecCurveBuilder = gsecCurveBuilder;
    }

    @Operation(summary = "Market-data feed status, circuit-breaker state, and data quality summary")
    @GetMapping("/market-data/status")
    public MarketDataFeedService.FeedStatus status() {
        return feed.status();
    }

    @Operation(summary = "Latest quotes across all tracked instruments with full provenance")
    @GetMapping("/market-data/quotes")
    public List<MarketQuote> allQuotes() {
        return feed.getAllLatestQuotes();
    }

    @Operation(summary = "Latest quote and provenance for a specific instrument")
    @GetMapping("/market-data/instruments/{id}")
    public MarketQuote instrumentQuote(@PathVariable String id) {
        return feed.getQuote(id)
                .orElseThrow(() -> new EngineException(ErrorCode.NOT_FOUND, "No market quote for instrument: " + id));
    }

    @Operation(summary = "Trigger market-data refresh across configured providers")
    @PostMapping("/market-data/refresh")
    public MarketDataFeedService.FeedStatus refresh() {
        feed.refresh(List.of());
        return feed.status();
    }

    @Operation(summary = "List all Phase 1 (EOD), Phase 2 (Intraday), and Phase 3 (Real-Time) providers")
    @GetMapping("/market-data/providers")
    public List<CanonicalMarketDataService.ProviderStatusView> providers() {
        return canonical.getProvidersStatus();
    }

    @Operation(summary = "Three-phase market data health and coverage summary")
    @GetMapping("/market-data/health")
    public Map<String, Object> marketDataHealth() {
        return Map.of(
                "totalInstruments", canonical.totalInstrumentsCount(),
                "totalObservations", canonical.totalObservationsCount(),
                "ingestionRuns", canonical.getIngestionRuns().size(),
                "qualityEvents", canonical.getQualityEvents().size(),
                "providers", canonical.getProvidersStatus()
        );
    }

    @Operation(summary = "Freshness distribution across latest canonical observations")
    @GetMapping("/market-data/freshness")
    public Map<String, Object> freshness() {
        var latest = canonical.getLatestObservations(500);
        long eodCount = latest.stream().filter(o -> o.qualityStatus() == DataQualityStatus.EOD).count();
        long liveCount = latest.stream().filter(o -> o.qualityStatus() == DataQualityStatus.LIVE).count();
        long delayedCount = latest.stream().filter(o -> o.qualityStatus() == DataQualityStatus.DELAYED).count();
        long staleCount = latest.stream().filter(o -> o.qualityStatus() == DataQualityStatus.STALE).count();
        return Map.of(
                "sampleSize", latest.size(),
                "EOD", eodCount,
                "LIVE", liveCount,
                "DELAYED", delayedCount,
                "STALE", staleCount
        );
    }

    @Operation(summary = "Search canonical NSE WDM instruments by sectype or ISIN/description")
    @GetMapping("/market-data/eod/instruments")
    public List<MarketInstrument> eodInstruments(
            @RequestParam(required = false) String sectype,
            @RequestParam(required = false) String q,
            @RequestParam(defaultValue = "50") int limit) {
        return canonical.searchInstruments(sectype, q, limit);
    }

    @Operation(summary = "Latest canonical EOD/Intraday/Real-Time observations")
    @GetMapping("/market-data/intraday")
    public List<CanonicalMarketObservation> latestObservations(@RequestParam(defaultValue = "50") int limit) {
        return canonical.getLatestObservations(limit);
    }

    @Operation(summary = "Best canonical observation for an ISIN using source-selection priority")
    @GetMapping("/market-data/intraday/{isin}")
    public SourceSelectionPolicy.SelectionDecision bestObservation(@PathVariable String isin) {
        return canonical.getLatestMarketState(isin)
                .orElseThrow(() -> new EngineException(ErrorCode.NOT_FOUND, "No canonical observation for ISIN: " + isin));
    }

    @Operation(summary = "Historical observations for an ISIN (anti-lookahead date filter)")
    @GetMapping("/market-data/history/{isin}")
    public List<CanonicalMarketObservation> history(
            @PathVariable String isin,
            @RequestParam(required = false) LocalDate from,
            @RequestParam(required = false) LocalDate to) {
        return canonical.getHistory(isin, from, to);
    }

    @Operation(summary = "Trigger Phase 1 EOD ingestion run")
    @PostMapping("/market-data/ingestion/run")
    public CanonicalMarketDataService.IngestionRunSummary triggerIngestion(
            @RequestParam(defaultValue = "false") boolean force) {
        return canonical.ingestNseEod(force);
    }

    @GetMapping("/market-data/ingestion/runs")
    public List<CanonicalMarketDataService.IngestionRunSummary> ingestionRuns() {
        return canonical.getIngestionRuns();
    }

    @Operation(summary = "Automated ingestion status, latest market date, parser version, and reconciliation summary")
    @GetMapping("/market-data/ingestion/status")
    public Map<String, Object> ingestionStatus() {
        return orchestrator.ingestionStatusSummary();
    }

    @Operation(summary = "Trigger date-range historical backfill with Indian holiday calendar awareness")
    @PostMapping("/market-data/ingestion/backfill")
    public AutomatedIngestionOrchestrator.BackfillResult backfill(
            @RequestParam LocalDate from,
            @RequestParam LocalDate to,
            @RequestParam(defaultValue = "false") boolean force) {
        return orchestrator.backfillDateRange(from, to, force);
    }

    @GetMapping("/market-data/quality-events")
    public List<CanonicalMarketDataService.QualityEventRecord> qualityEvents() {
        return canonical.getQualityEvents();
    }

    @Operation(summary = "Date-to-date instrument-master & trade reconciliation summaries")
    @GetMapping("/market-data/reconciliation")
    public List<NseCorporateBondCsvParser.ReconciliationSummary> reconciliation() {
        return canonical.getReconciliations();
    }

    @Operation(summary = "Historical instrument-master snapshots for an ISIN across report dates")
    @GetMapping("/market-data/instruments/{isin}/history")
    public List<NseCorporateBondCsvParser.InstrumentSnapshot> instrumentHistory(@PathVariable String isin) {
        return canonical.getInstrumentHistory(isin);
    }

    @Operation(summary = "Value an NSE WDM instrument using its genuine persisted EOD observation")
    @PostMapping("/market-data/price-from-observation/{isin}")
    public Map<String, Object> priceFromObservation(
            @PathVariable String isin,
            @RequestParam(required = false) LocalDate settlementDate) {
        MarketInstrument inst = canonical.getInstrument(isin)
                .orElseThrow(() -> new EngineException(ErrorCode.NOT_FOUND, "Instrument not found: " + isin));
        var decision = canonical.getLatestMarketState(isin)
                .orElseThrow(() -> new EngineException(ErrorCode.NOT_FOUND, "No market observation for ISIN: " + isin));
        var obs = decision.selected();
        if (inst.issueDate() == null || inst.maturityDate() == null || inst.couponRate() == null) {
            throw new EngineException(ErrorCode.INVALID_TERMS, "Instrument lacks complete coupon/maturity terms: " + isin);
        }
        LocalDate settle = settlementDate != null ? settlementDate
                : (obs.marketDate() != null ? obs.marketDate().plusDays(1) : LocalDate.now());
        int freq = inst.couponFrequency() != null ? inst.couponFrequency() : 2;
        BondTerms terms = BondTerms.fixed(isin, inst.couponRate().doubleValue(), freq,
                inst.issueDate(), inst.maturityDate(), DayCountConvention.ACT_365F);
        PricingContext ctx = PricingContext.build(terms,
                CashFlowGenerator.generate(Bond.of(terms), WeekendOnlyCalendar.INSTANCE), settle);
        CalculationTrace trace = new CalculationTrace();

        BigDecimal obsPrice = obs.lastTradedPrice() != null ? obs.lastTradedPrice() : obs.cleanPrice();
        double y = obs.lastTradedYield() != null ? obs.lastTradedYield().doubleValue()
                : YieldSolver.solve(ctx, obsPrice, YieldSolver.PriceType.CLEAN, Compounding.PERIODIC, trace).yield();
        PriceResult pr = PriceFromYield.price(ctx, y, Compounding.PERIODIC, trace);

        var out = new java.util.LinkedHashMap<String, Object>();
        out.put("isin", isin);
        out.put("issueDesc", inst.issueDesc());
        out.put("settlementDate", settle);
        out.put("observationQualityStatus", obs.qualityStatus());
        out.put("observationProvider", obs.providerId());
        out.put("observationMarketDate", obs.marketDate() != null ? obs.marketDate() : "");
        out.put("selectionExplanation", decision.explanation());
        out.put("observedPrice", obsPrice != null ? obsPrice : "");
        out.put("impliedOrObservedYield", y);
        out.put("engineCleanPrice", pr.clean());
        out.put("engineDirtyPrice", pr.dirty());
        out.put("engineAccruedInterest", pr.accrued());
        return out;
    }

    @Operation(summary = "Upload an immutable curve snapshot")
    @PostMapping("/curves")
    public CurveResponse uploadCurve(@Valid @RequestBody CurveUploadRequest req) {
        return curves.upload(req);
    }

    @Operation(summary = "Retrieve a curve snapshot by versionId")
    @GetMapping("/curves/{id}")
    public CurveResponse getCurve(@PathVariable String id) {
        return curves.get(id);
    }

    @Operation(summary = "Construct and persist a versioned G-Sec benchmark yield curve from genuine NSE WDM observations")
    @PostMapping("/market-data/curves/gsec/build")
    public GsecYieldCurveBuilder.CurveBuildResult buildGsecCurve(@RequestParam(required = false) LocalDate asOf) {
        return gsecCurveBuilder.buildFromGenuineWdm(asOf != null ? asOf : LocalDate.of(2026, 12, 4));
    }

    @Operation(summary = "Compute corporate bond spread against the genuine G-Sec benchmark curve as of a date")
    @GetMapping("/market-data/spreads/{isin}")
    public GsecYieldCurveBuilder.CorporateSpreadResult corporateSpread(
            @PathVariable String isin,
            @RequestParam(required = false) LocalDate asOf) {
        return gsecCurveBuilder.computeCorporateSpread(isin, asOf != null ? asOf : LocalDate.of(2026, 12, 4));
    }
}
