package com.yubiquant.adversarial;

import com.yubiquant.engine.backtest.BacktestEngine;
import com.yubiquant.engine.calendar.WeekendOnlyCalendar;
import com.yubiquant.engine.credit.CreditRating;
import com.yubiquant.engine.credit.CreditSpreadCurve;
import com.yubiquant.engine.credit.HazardCurve;
import com.yubiquant.engine.daycount.DayCountConvention;
import com.yubiquant.engine.instrument.BondTerms;
import com.yubiquant.engine.instrument.InstrumentMaster;
import com.yubiquant.engine.marketdata.DataQualityStatus;
import com.yubiquant.engine.portfolio.OptimizationRequest;
import com.yubiquant.engine.portfolio.OptimizationResult;
import com.yubiquant.engine.portfolio.PortfolioHolding;
import com.yubiquant.engine.portfolio.PortfolioOptimizer;
import com.yubiquant.engine.scenario.UnifiedScenarioEngine;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Parts 6, 7, 8, 9 Adversarial Credit, Optimizer, Scenario & Backtesting Suite.
 */
class AdversarialRiskAndPortfolioTest {

    private static InstrumentMaster inst(String id, String issuer, String sector, String rating, double coupon, int matYear, double minLot) {
        BondTerms terms = BondTerms.fixed(id, coupon, 2,
                LocalDate.of(2024, 1, 15), LocalDate.of(matYear, 1, 15), DayCountConvention.ACT_365F);
        return new InstrumentMaster(id, id, id, issuer, issuer, InstrumentMaster.IssuerType.CORPORATE,
                sector, "INR", BigDecimal.valueOf(100), InstrumentMaster.TaxClassification.TAXABLE,
                rating, InstrumentMaster.Seniority.SENIOR_SECURED, InstrumentMaster.ListingStatus.LISTED,
                BigDecimal.valueOf(minLot), BigDecimal.valueOf(minLot), InstrumentMaster.LiquidityTier.HIGH,
                terms, List.of(), List.of(), List.of());
    }

    @Test
    void hazardCurveZeroExtremeAndMonotonicityInvariants() {
        // Zero hazard -> S(t) = 1.0, PD(t) = 0.0
        HazardCurve zeroH = new HazardCurve(List.of(new HazardCurve.HazardSegment(10.0, 0.0)), 0.40);
        assertThat(zeroH.survivalProbability(5.0)).isEqualTo(1.0);
        assertThat(zeroH.cumulativeDefaultProbability(5.0)).isEqualTo(0.0);

        // Piecewise non-negative hazard -> S(t) strictly in [0,1] and non-increasing
        CreditSpreadCurve sc = new CreditSpreadCurve("C", "I", "S", CreditRating.BB, "T",
                java.time.Instant.now(), java.time.Instant.now(), DataQualityStatus.FALLBACK,
                List.of(new CreditSpreadCurve.SpreadNode(1.0, 200.0),
                        new CreditSpreadCurve.SpreadNode(5.0, 500.0),
                        new CreditSpreadCurve.SpreadNode(10.0, 900.0)));
        HazardCurve hc = HazardCurve.fromSpreadCurve(sc, 0.0); // 0% recovery
        double prevS = 1.0;
        for (int t = 1; t <= 20; t++) {
            double s = hc.survivalProbability(t * 0.5);
            assertThat(s).isBetween(0.0, prevS);
            prevS = s;
        }
    }

    @Test
    void optimizerInfeasibilityBudgetBelowLotRatingFloorAndDeterminism() {
        LocalDate asOf = LocalDate.of(2026, 6, 15);
        List<OptimizationRequest.CandidateBond> universe = List.of(
                new OptimizationRequest.CandidateBond(inst("B1", "ISS1", "POWER", "AA", 0.08, 2030, 100000), 0.08, 100, DataQualityStatus.FALLBACK),
                new OptimizationRequest.CandidateBond(inst("B2", "ISS2", "NBFC", "BBB", 0.095, 2031, 100000), 0.095, 250, DataQualityStatus.FALLBACK)
        );

        // 1. Budget below minimum lot (50,000 < 100,000) -> INFEASIBLE (never OPTIMAL)
        var lowBudget = PortfolioOptimizer.optimize(new OptimizationRequest(
                asOf, OptimizationRequest.Strategy.LADDER, new BigDecimal("50000"),
                0.5, 10.0, Double.MAX_VALUE, 20.0, CreditRating.BBB_MINUS, 50.0, 100.0,
                InstrumentMaster.LiquidityTier.LOW, "INR", List.of(), 2000L, universe), WeekendOnlyCalendar.INSTANCE);
        assertThat(lowBudget.status()).isEqualTo(OptimizationResult.OptimalityStatus.INFEASIBLE);
        assertThat(lowBudget.infeasibilityReasons()).isNotEmpty();

        // 2. Rating floor AAA excludes both AA and BBB -> INFEASIBLE
        var highRating = PortfolioOptimizer.optimize(new OptimizationRequest(
                asOf, OptimizationRequest.Strategy.CAPITAL_PRESERVATION, new BigDecimal("1000000"),
                0.5, 10.0, Double.MAX_VALUE, 20.0, CreditRating.AAA, 50.0, 100.0,
                InstrumentMaster.LiquidityTier.LOW, "INR", List.of(), 2000L, universe), WeekendOnlyCalendar.INSTANCE);
        assertThat(highRating.status()).isEqualTo(OptimizationResult.OptimalityStatus.INFEASIBLE);
        assertThat(highRating.rejectedCandidates()).hasSize(2);

        // 3. Repeated identical feasible requests are deterministic
        OptimizationRequest feasibleReq = new OptimizationRequest(
                asOf, OptimizationRequest.Strategy.LADDER, new BigDecimal("1000000"),
                0.5, 10.0, Double.MAX_VALUE, 20.0, CreditRating.BBB, 60.0, 100.0,
                InstrumentMaster.LiquidityTier.LOW, "INR", List.of(), 2000L, universe);
        var r1 = PortfolioOptimizer.optimize(feasibleReq, WeekendOnlyCalendar.INSTANCE);
        var r2 = PortfolioOptimizer.optimize(feasibleReq, WeekendOnlyCalendar.INSTANCE);
        assertThat(r1.allocatedCapital()).isEqualByComparingTo(r2.allocatedCapital());
        assertThat(r1.allocations()).hasSameSizeAs(r2.allocations());
    }

    @Test
    void zeroShockScenarioReconcilesToZeroPnlAndCombinedShockSeparatesComponents() {
        LocalDate asOf = LocalDate.of(2026, 6, 15);
        List<PortfolioHolding> holdings = List.of(
                new PortfolioHolding(inst("B1", "ISS1", "POWER", "AA", 0.08, 2030, 100000),
                        new BigDecimal("1000000"), 0.08, 100.0, DataQualityStatus.FALLBACK)
        );

        var zeroShock = UnifiedScenarioEngine.run(holdings,
                new UnifiedScenarioEngine.StressScenario("Z", "Zero Shock",
                        UnifiedScenarioEngine.ScenarioType.CUSTOM, 0, 0, 0, 0, 0, null),
                asOf, WeekendOnlyCalendar.INSTANCE);
        assertThat(zeroShock.totalPnl()).isEqualByComparingTo(BigDecimal.ZERO);

        var combined = UnifiedScenarioEngine.run(holdings,
                new UnifiedScenarioEngine.StressScenario("C", "Rate+Spread+Default",
                        UnifiedScenarioEngine.ScenarioType.COMBINED_MACRO_STRESS, 50, 75, 100, 150, 30, "ISS1"),
                asOf, WeekendOnlyCalendar.INSTANCE);
        assertThat(combined.totalRatePnl().signum()).isNegative();
        assertThat(combined.totalSpreadPnl().signum()).isNegative();
        assertThat(combined.totalCreditLossImpact().signum()).isNegative();
        assertThat(combined.totalPnl()).isEqualByComparingTo(
                combined.totalRatePnl().add(combined.totalSpreadPnl()).add(combined.totalCreditLossImpact()));
    }

    @Test
    void backtestAntiLookaheadBiasVerified() {
        List<InstrumentMaster> universe = List.of(
                inst("B1", "ISS1", "POWER", "AAA", 0.075, 2030, 100000),
                inst("B2", "ISS2", "BANKING", "AA", 0.085, 2031, 100000)
        );

        var t0 = new BacktestEngine.HistoricalSnapshot(LocalDate.of(2025, 1, 1),
                Map.of("B1", 0.075, "B2", 0.085), Map.of("B1", 50.0, "B2", 120.0), 0.5);
        var t1Normal = new BacktestEngine.HistoricalSnapshot(LocalDate.of(2025, 4, 1),
                Map.of("B1", 0.076, "B2", 0.086), Map.of("B1", 50.0, "B2", 120.0), 0.5);
        var t1Crash = new BacktestEngine.HistoricalSnapshot(LocalDate.of(2025, 4, 1),
                Map.of("B1", 0.076, "B2", 0.250), Map.of("B1", 50.0, "B2", 1800.0), -5.0);

        var repA = BacktestEngine.run(new BacktestEngine.BacktestRequest(
                "A", LocalDate.of(2025, 1, 1), LocalDate.of(2025, 4, 1),
                new BigDecimal("1000000"), OptimizationRequest.Strategy.LADDER,
                BacktestEngine.RebalanceFrequency.QUARTERLY, 0.0, 6.5,
                universe, List.of(t0, t1Normal)), WeekendOnlyCalendar.INSTANCE);

        var repB = BacktestEngine.run(new BacktestEngine.BacktestRequest(
                "B", LocalDate.of(2025, 1, 1), LocalDate.of(2025, 4, 1),
                new BigDecimal("1000000"), OptimizationRequest.Strategy.LADDER,
                BacktestEngine.RebalanceFrequency.QUARTERLY, 0.0, 6.5,
                universe, List.of(t0, t1Crash)), WeekendOnlyCalendar.INSTANCE);

        // At t0 (index 0), initial portfolio value must be identical regardless of what happens at t1!
        assertThat(repA.equityCurve().get(0).portfolioValue())
                .isEqualByComparingTo(repB.equityCurve().get(0).portfolioValue());
    }
}
