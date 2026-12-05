package com.yubiquant.api;

import com.yubiquant.application.PlatformRegistryService;
import com.yubiquant.engine.backtest.BacktestEngine;
import com.yubiquant.engine.credit.CreditRating;
import com.yubiquant.engine.credit.CreditRiskCalculator;
import com.yubiquant.engine.lifecycle.LifecycleRequest;
import com.yubiquant.engine.marketdata.DataQualityStatus;
import com.yubiquant.engine.portfolio.InvestorProfile;
import com.yubiquant.engine.portfolio.OptimizationRequest;
import com.yubiquant.engine.portfolio.OptimizationResult;
import com.yubiquant.engine.portfolio.PortfolioAnalyticsEngine;
import com.yubiquant.engine.scenario.UnifiedScenarioEngine;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.client.TestRestTemplate;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class PlatformApiIntegrationTest {

    @Autowired
    private TestRestTemplate rest;

    @Test
    void journeyAAndE_instrumentsAndMarketDataProvenance() {
        ResponseEntity<Object[]> instResp = rest.getForEntity("/api/v1/instruments", Object[].class);
        assertThat(instResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(instResp.getBody()).hasSizeGreaterThanOrEqualTo(10);

        var statusResp = rest.getForEntity("/api/v1/market-data/status",
                com.yubiquant.application.marketdata.MarketDataFeedService.FeedStatus.class);
        assertThat(statusResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(statusResp.getBody().overallQualityStatus()).isEqualTo(DataQualityStatus.FALLBACK);
    }

    @Test
    void journeyB_lifecycleSimulationAndRetrieval() {
        var req = new LifecycleApiController.SimulateLifecycleApiRequest(
                "IN0020250010",
                LocalDate.of(2025, 4, 15),
                new BigDecimal("500000"),
                0.0710, null,
                LocalDate.of(2028, 4, 15),
                LifecycleRequest.ExitMode.EARLY_SALE_BY_YIELD,
                0.0650, null, null, 0.060, true, null);

        var resp = rest.postForEntity("/api/v1/lifecycle/simulate", req,
                LifecycleApiController.LifecycleRunResponse.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(resp.getBody().simulationId()).isNotBlank();
        assertThat(resp.getBody().result().returns().netProfit().signum()).isPositive();

        var getResp = rest.getForEntity("/api/v1/lifecycle/" + resp.getBody().simulationId() + "/returns",
                com.yubiquant.engine.lifecycle.LifecycleResult.ReturnDecomposition.class);
        assertThat(getResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(getResp.getBody().netProfit()).isEqualByComparingTo(resp.getBody().result().returns().netProfit());
    }

    @Test
    void journeyC_creditAnalysisAndStress() {
        var req = new CreditApiController.CreditAnalyzeRequest(
                "INE134E08LL2", LocalDate.of(2026, 6, 15), new BigDecimal("1000000"), null, null, null);
        var resp = rest.postForEntity("/api/v1/credit/analyze", req, CreditRiskCalculator.BondCreditAnalysis.class);
        assertThat(resp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(resp.getBody().expectedCreditLoss().signum()).isPositive();
        assertThat(resp.getBody().survivalProbabilityToMaturity()).isBetween(0.0, 1.0);
    }

    @Test
    void journeyD_portfolioAnalyticsOptimizationAndDecisionIntelligence() {
        var analyticsResp = rest.getForEntity("/api/v1/portfolios/DESK-INR-CORE/analytics?asOf=2026-06-15",
                PortfolioAnalyticsEngine.PortfolioAnalyticsReport.class);
        assertThat(analyticsResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(analyticsResp.getBody().totalMarketValue().signum()).isPositive();

        var optReq = new PortfolioApiController.RunOptimizationApiRequest(
                LocalDate.of(2026, 6, 15),
                OptimizationRequest.Strategy.LADDER,
                new BigDecimal("2000000"),
                1.0, 10.0, null, 15.0, "AA", 40.0, 60.0, null, List.of());
        var optResp = rest.postForEntity("/api/v1/optimization/run", optReq,
                PortfolioApiController.OptimizationRunResponse.class);
        assertThat(optResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(optResp.getBody().result().status())
                .isIn(OptimizationResult.OptimalityStatus.OPTIMAL, OptimizationResult.OptimalityStatus.FEASIBLE);

        var profile = new InvestorProfile(
                "INV-TEST-1", new BigDecimal("1500000"), 5.0, BigDecimal.ZERO,
                com.yubiquant.engine.instrument.InstrumentMaster.LiquidityTier.MEDIUM,
                InvestorProfile.RiskLevel.AGGRESSIVE, InvestorProfile.RiskLevel.CONSERVATIVE,
                CreditRating.AA, 1.0, 6.0, "INR", List.of(), 7.5, null);
        rest.postForEntity("/api/v1/investor/profile", profile, InvestorProfile.class);

        var recResp = rest.postForEntity("/api/v1/recommendations/generate",
                new PortfolioApiController.GenerateRecommendationRequest("INV-TEST-1", LocalDate.of(2026, 6, 15)),
                PortfolioApiController.RecommendationRunResponse.class);
        assertThat(recResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(recResp.getBody().report().riskCapacityMismatchWarning()).isTrue();
        assertThat(recResp.getBody().report().effectiveRiskBudget()).isEqualTo(InvestorProfile.RiskLevel.CONSERVATIVE);
    }

    @Test
    void journeyF_unifiedScenarioAndHistoricalBacktest() {
        var scenario = new UnifiedScenarioEngine.StressScenario(
                "STRESS-1", "Bear Steepener + Credit Widening",
                UnifiedScenarioEngine.ScenarioType.COMBINED_MACRO_STRESS,
                25.0, 75.0, 125.0, 50.0, 0.0, null);
        var scenResp = rest.postForEntity("/api/v1/portfolios/DESK-INR-CORE/scenarios?asOf=2026-06-15",
                scenario, UnifiedScenarioEngine.ScenarioReport.class);
        assertThat(scenResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(scenResp.getBody().totalRatePnl().signum()).isNegative();
        assertThat(scenResp.getBody().totalSpreadPnl().signum()).isNegative();

        var btReq = new PortfolioApiController.RunBacktestApiRequest(
                LocalDate.of(2025, 1, 1), LocalDate.of(2026, 6, 1),
                new BigDecimal("1000000"), OptimizationRequest.Strategy.LADDER,
                BacktestEngine.RebalanceFrequency.QUARTERLY, 5.0, 6.5);
        var btResp = rest.postForEntity("/api/v1/backtests", btReq, BacktestEngine.BacktestReport.class);
        assertThat(btResp.getStatusCode()).isEqualTo(HttpStatus.OK);
        assertThat(btResp.getBody().sufficientHistory()).isTrue();
        assertThat(btResp.getBody().equityCurve()).isNotEmpty();
    }
}
