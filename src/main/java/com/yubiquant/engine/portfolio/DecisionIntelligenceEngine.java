package com.yubiquant.engine.portfolio;

import com.yubiquant.engine.calendar.HolidayCalendar;
import com.yubiquant.engine.marketdata.DataQualityStatus;
import com.yubiquant.engine.trace.CalculationTrace;

import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * Deterministic, explainable investor decision intelligence engine.
 * Evaluates suitability (separating risk tolerance from risk capacity),
 * optimizes candidate strategies, and produces a ranked recommendation with trace.
 */
public final class DecisionIntelligenceEngine {

    private DecisionIntelligenceEngine() {}

    public record RecommendationReport(
            String investorId,
            InvestorProfile.RiskLevel effectiveRiskBudget,
            boolean riskCapacityMismatchWarning,
            DataQualityStatus dataQualityStatus,
            OptimizationResult recommendedPortfolio,
            List<OptimizationResult> alternativePortfolios,
            List<String> reasonsForSelection,
            List<String> risksAndLimitations,
            CalculationTrace trace
    ) {}

    public static RecommendationReport recommend(
            InvestorProfile profile,
            List<OptimizationRequest.CandidateBond> universe,
            LocalDate asOf,
            HolidayCalendar calendar) {

        CalculationTrace trace = new CalculationTrace()
                .add("investorId", profile.investorId())
                .add("riskTolerance", profile.riskTolerance().name())
                .add("riskCapacity", profile.riskCapacity().name())
                .add("effectiveRiskBudget", profile.effectiveRiskBudget().name());

        List<String> risks = new ArrayList<>();
        if (profile.hasRiskCapacityMismatch()) {
            risks.add("Risk tolerance (" + profile.riskTolerance() + ") exceeds objective risk capacity ("
                    + profile.riskCapacity() + "); portfolio constrained to " + profile.effectiveRiskBudget() + ".");
        }

        DataQualityStatus worstQuality = universe.stream()
                .map(OptimizationRequest.CandidateBond::dataQuality)
                .max(Comparator.comparingInt(Enum::ordinal))
                .orElse(DataQualityStatus.UNAVAILABLE);
        if (worstQuality != DataQualityStatus.LIVE) {
            risks.add("Recommendations use " + worstQuality + " market data rather than a verified LIVE feed.");
        }

        double maxIssuerCap = switch (profile.effectiveRiskBudget()) {
            case CONSERVATIVE -> 25.0;
            case MODERATE -> 35.0;
            case AGGRESSIVE -> 50.0;
        };

        List<OptimizationRequest.Strategy> strategies = switch (profile.effectiveRiskBudget()) {
            case CONSERVATIVE -> List.of(
                    OptimizationRequest.Strategy.CAPITAL_PRESERVATION,
                    OptimizationRequest.Strategy.LADDER,
                    OptimizationRequest.Strategy.DURATION_MATCHING);
            case MODERATE -> List.of(
                    OptimizationRequest.Strategy.LADDER,
                    OptimizationRequest.Strategy.DURATION_MATCHING,
                    OptimizationRequest.Strategy.INCOME_ORIENTED);
            case AGGRESSIVE -> List.of(
                    OptimizationRequest.Strategy.INCOME_ORIENTED,
                    OptimizationRequest.Strategy.BARBELL,
                    OptimizationRequest.Strategy.LADDER);
        };

        List<OptimizationResult> results = new ArrayList<>();
        for (OptimizationRequest.Strategy strat : strategies) {
            OptimizationRequest req = new OptimizationRequest(
                    asOf, strat, profile.investmentAmount(),
                    profile.targetDurationMin(), profile.targetDurationMax() > 0 ? profile.targetDurationMax() : profile.horizonYears() * 1.2,
                    Double.MAX_VALUE, profile.horizonYears() * 1.5,
                    profile.minCreditRating(), maxIssuerCap, 60.0,
                    profile.liquidityRequirement(), profile.preferredCurrency(),
                    profile.excludedSectors(), 3000L, universe);
            results.add(PortfolioOptimizer.optimize(req, calendar));
        }

        results.sort(Comparator
                .comparing((OptimizationResult r) -> r.status() == OptimizationResult.OptimalityStatus.OPTIMAL ? 0
                        : r.status() == OptimizationResult.OptimalityStatus.FEASIBLE ? 1 : 2)
                .thenComparing(Comparator.comparingDouble(OptimizationResult::objectiveScore).reversed()));

        OptimizationResult best = results.get(0);
        List<OptimizationResult> alts = results.subList(1, results.size());

        List<String> reasons = new ArrayList<>();
        if (best.status() == OptimizationResult.OptimalityStatus.INFEASIBLE) {
            reasons.add("No strategy satisfied all investor constraints simultaneously; review infeasibility reasons.");
        } else {
            reasons.add("Selected " + best.strategy() + " strategy with status " + best.status() + ".");
            reasons.add(String.format("Achieved portfolio yield %.2f%%, modified duration %.2fy, and ECL %s.",
                    best.analytics().weightedYieldPct(), best.analytics().portfolioModifiedDuration(),
                    best.analytics().totalExpectedCreditLoss().toPlainString()));
        }

        return new RecommendationReport(
                profile.investorId(),
                profile.effectiveRiskBudget(),
                profile.hasRiskCapacityMismatch(),
                worstQuality,
                best,
                alts,
                reasons,
                risks,
                trace
        );
    }
}
