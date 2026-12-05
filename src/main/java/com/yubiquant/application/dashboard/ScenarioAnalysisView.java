package com.yubiquant.application.dashboard;

import java.time.LocalDate;
import java.util.List;

/** Full-reprice parallel discount-yield scenario results for the dashboard's demo bond book. */
public record ScenarioAnalysisView(
        LocalDate asOf,
        String currency,
        String methodology,
        List<Scenario> scenarios) {

    public record Scenario(
            int shockBp,
            double parallelYieldShift,
            double marketValue,
            double pnl,
            double pnlPct,
            double weightedYield,
            double modifiedDuration,
            double convexity,
            double dv01,
            List<HoldingScenario> holdings) {}

    public record HoldingScenario(
            String bondId,
            String name,
            double baseYield,
            double scenarioYield,
            double cleanPrice,
            double dirtyPrice,
            double accruedInterest,
            double marketValue,
            double pnl,
            double pnlPct,
            double modifiedDuration,
            double convexity,
            double dv01) {}
}
