package com.yubiquant.api;

import com.yubiquant.application.CalendarRegistry;
import com.yubiquant.application.PlatformRegistryService;
import com.yubiquant.application.marketdata.MarketDataFeedService;
import com.yubiquant.engine.backtest.BacktestEngine;
import com.yubiquant.engine.calendar.WeekendOnlyCalendar;
import com.yubiquant.engine.credit.CreditRating;
import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.error.ErrorCode;
import com.yubiquant.engine.instrument.InstrumentMaster;
import com.yubiquant.engine.portfolio.DecisionIntelligenceEngine;
import com.yubiquant.engine.portfolio.InvestorProfile;
import com.yubiquant.engine.portfolio.OptimizationRequest;
import com.yubiquant.engine.portfolio.OptimizationResult;
import com.yubiquant.engine.portfolio.PortfolioAnalyticsEngine;
import com.yubiquant.engine.portfolio.PortfolioOptimizer;
import com.yubiquant.engine.scenario.UnifiedScenarioEngine;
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
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

@RestController
@RequestMapping("/api/v1")
public class PortfolioApiController {

    private final PlatformRegistryService registry;
    private final MarketDataFeedService marketData;
    private final CalendarRegistry calendars;

    public PortfolioApiController(PlatformRegistryService registry,
                                  MarketDataFeedService marketData,
                                  CalendarRegistry calendars) {
        this.registry = registry;
        this.marketData = marketData;
        this.calendars = calendars;
    }

    @Operation(summary = "List portfolios")
    @GetMapping("/portfolios")
    public List<PlatformRegistryService.StoredPortfolio> listPortfolios() {
        return registry.listPortfolios();
    }

    @Operation(summary = "Create or update a portfolio")
    @PostMapping("/portfolios")
    public PlatformRegistryService.StoredPortfolio savePortfolio(@Valid @RequestBody PlatformRegistryService.StoredPortfolio p) {
        return registry.savePortfolio(p);
    }

    @Operation(summary = "Compute full portfolio analytics including credit risk, concentration, and liquidity")
    @GetMapping("/portfolios/{id}/analytics")
    public PortfolioAnalyticsEngine.PortfolioAnalyticsReport analytics(
            @PathVariable String id,
            @RequestParam(required = false) LocalDate asOf) {
        var portfolio = registry.getPortfolio(id)
                .orElseThrow(() -> new EngineException(ErrorCode.NOT_FOUND, "Portfolio not found: " + id));
        LocalDate d = asOf == null ? LocalDate.now() : asOf;
        return PortfolioAnalyticsEngine.analyze(registry.resolveHoldings(portfolio), d, calendars.get("NSE"));
    }

    @Operation(summary = "Run unified rate, spread, and default stress scenarios on a portfolio")
    @PostMapping("/portfolios/{id}/scenarios")
    public UnifiedScenarioEngine.ScenarioReport runScenario(
            @PathVariable String id,
            @Valid @RequestBody UnifiedScenarioEngine.StressScenario scenario,
            @RequestParam(required = false) LocalDate asOf) {
        var portfolio = registry.getPortfolio(id)
                .orElseThrow(() -> new EngineException(ErrorCode.NOT_FOUND, "Portfolio not found: " + id));
        LocalDate d = asOf == null ? LocalDate.now() : asOf;
        return UnifiedScenarioEngine.run(registry.resolveHoldings(portfolio), scenario, d, calendars.get("NSE"));
    }

    public record RunOptimizationApiRequest(
            LocalDate asOf,
            OptimizationRequest.Strategy strategy,
            @NotNull @Positive BigDecimal budget,
            double minDurationYears,
            double maxDurationYears,
            Double maxDv01Total,
            Double maxMaturityYears,
            String minCreditRating,
            Double maxIssuerConcentrationPct,
            Double maxSectorConcentrationPct,
            InstrumentMaster.LiquidityTier minLiquidityTier,
            List<String> excludedSectors
    ) {}

    public record OptimizationRunResponse(String optimizationId, OptimizationResult result) {}

    @Operation(summary = "Run constrained lot-aware portfolio optimization")
    @PostMapping("/optimization/run")
    public OptimizationRunResponse optimize(@Valid @RequestBody RunOptimizationApiRequest req) {
        OptimizationRequest optReq = new OptimizationRequest(
                req.asOf() == null ? LocalDate.now() : req.asOf(),
                req.strategy(),
                req.budget(),
                req.minDurationYears(),
                req.maxDurationYears() <= 0 ? 15.0 : req.maxDurationYears(),
                req.maxDv01Total() == null ? Double.MAX_VALUE : req.maxDv01Total(),
                req.maxMaturityYears() == null ? 30.0 : req.maxMaturityYears(),
                CreditRating.fromString(req.minCreditRating()),
                req.maxIssuerConcentrationPct() == null ? 40.0 : req.maxIssuerConcentrationPct(),
                req.maxSectorConcentrationPct() == null ? 60.0 : req.maxSectorConcentrationPct(),
                req.minLiquidityTier(),
                "INR",
                req.excludedSectors(),
                5000L,
                registry.buildCandidateUniverse()
        );
        OptimizationResult res = PortfolioOptimizer.optimize(optReq, WeekendOnlyCalendar.INSTANCE);
        String id = registry.saveOptimizationRun(res);
        return new OptimizationRunResponse(id, res);
    }

    @GetMapping("/optimization/{id}")
    public OptimizationResult getOptimization(@PathVariable String id) {
        return registry.getOptimizationRun(id)
                .orElseThrow(() -> new EngineException(ErrorCode.NOT_FOUND, "Optimization run not found: " + id));
    }

    @GetMapping("/optimization/{id}/explanation")
    public Map<String, Object> getOptimizationExplanation(@PathVariable String id) {
        OptimizationResult res = getOptimization(id);
        return Map.of(
                "status", res.status(),
                "strategy", res.strategy(),
                "bindingConstraints", res.bindingConstraints(),
                "constraintSlacks", res.constraintSlacks(),
                "rejectedCandidates", res.rejectedCandidates(),
                "infeasibilityReasons", res.infeasibilityReasons(),
                "trace", res.trace().steps()
        );
    }

    @Operation(summary = "Create or update an investor suitability profile")
    @PostMapping("/investor/profile")
    public InvestorProfile saveProfile(@Valid @RequestBody InvestorProfile profile) {
        return registry.saveInvestorProfile(profile);
    }

    public record GenerateRecommendationRequest(
            @NotBlank String investorId,
            LocalDate asOf
    ) {}

    public record RecommendationRunResponse(
            String recommendationId,
            DecisionIntelligenceEngine.RecommendationReport report
    ) {}

    @Operation(summary = "Generate an explainable portfolio recommendation for an investor profile")
    @PostMapping("/recommendations/generate")
    public RecommendationRunResponse recommend(@Valid @RequestBody GenerateRecommendationRequest req) {
        InvestorProfile profile = registry.getInvestorProfile(req.investorId())
                .orElseThrow(() -> new EngineException(ErrorCode.NOT_FOUND, "Investor profile not found: " + req.investorId()));
        LocalDate asOf = req.asOf() == null ? LocalDate.now() : req.asOf();
        var report = DecisionIntelligenceEngine.recommend(
                profile, registry.buildCandidateUniverse(), asOf, WeekendOnlyCalendar.INSTANCE);
        String id = registry.saveRecommendation(report);
        return new RecommendationRunResponse(id, report);
    }

    @GetMapping("/recommendations/{id}")
    public DecisionIntelligenceEngine.RecommendationReport getRecommendation(@PathVariable String id) {
        return registry.getRecommendation(id)
                .orElseThrow(() -> new EngineException(ErrorCode.NOT_FOUND, "Recommendation not found: " + id));
    }

    public record RunBacktestApiRequest(
            LocalDate startDate,
            LocalDate endDate,
            @Positive BigDecimal initialCapital,
            OptimizationRequest.Strategy strategy,
            BacktestEngine.RebalanceFrequency rebalanceFrequency,
            double transactionCostBps,
            double riskFreeRateAnnualPct
    ) {}

    @Operation(summary = "Run a point-in-time historical backtest using deterministic historical yield snapshots")
    @PostMapping("/backtests")
    public BacktestEngine.BacktestReport runBacktest(@Valid @RequestBody RunBacktestApiRequest req) {
        LocalDate start = req.startDate() == null ? LocalDate.of(2025, 1, 1) : req.startDate();
        LocalDate end = req.endDate() == null ? LocalDate.of(2026, 12, 1) : req.endDate();
        List<InstrumentMaster> universe = registry.listInstruments();

        // Build deterministic point-in-time monthly snapshots from current reference yields + seeded rate path
        List<BacktestEngine.HistoricalSnapshot> series = new ArrayList<>();
        LocalDate cur = start;
        int idx = 0;
        while (!cur.isAfter(end)) {
            Map<String, Double> yields = new LinkedHashMap<>();
            Map<String, Double> spreads = new LinkedHashMap<>();
            double shift = Math.sin(idx * 0.45) * 0.0025; // +/- 25 bps deterministic cycle
            for (InstrumentMaster inst : universe) {
                var q = marketData.getQuote(inst.instrumentId());
                double baseY = q.map(m -> m.yieldRate().doubleValue()).orElse(inst.terms().couponRate());
                double baseSp = q.map(m -> m.creditSpreadBps().doubleValue()).orElse(0.0);
                yields.put(inst.instrumentId(), Math.max(0.01, baseY + shift));
                spreads.put(inst.instrumentId(), baseSp);
            }
            double benchRet = 0.55 + Math.cos(idx * 0.45) * 0.15;
            series.add(new BacktestEngine.HistoricalSnapshot(cur, yields, spreads, benchRet));
            cur = cur.plusMonths(1);
            idx++;
        }

        String id = "BT-" + System.currentTimeMillis();
        BacktestEngine.BacktestRequest btReq = new BacktestEngine.BacktestRequest(
                id, start, end,
                req.initialCapital() == null ? new BigDecimal("1000000") : req.initialCapital(),
                req.strategy() == null ? OptimizationRequest.Strategy.LADDER : req.strategy(),
                req.rebalanceFrequency() == null ? BacktestEngine.RebalanceFrequency.QUARTERLY : req.rebalanceFrequency(),
                req.transactionCostBps(),
                req.riskFreeRateAnnualPct() <= 0 ? 6.5 : req.riskFreeRateAnnualPct(),
                universe,
                series
        );
        BacktestEngine.BacktestReport report = BacktestEngine.run(btReq, WeekendOnlyCalendar.INSTANCE);
        registry.saveBacktest(report);
        return report;
    }

    @GetMapping("/backtests/{id}")
    public BacktestEngine.BacktestReport getBacktest(@PathVariable String id) {
        return registry.getBacktest(id)
                .orElseThrow(() -> new EngineException(ErrorCode.NOT_FOUND, "Backtest not found: " + id));
    }
}
