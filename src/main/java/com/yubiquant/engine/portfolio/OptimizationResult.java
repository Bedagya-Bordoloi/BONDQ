package com.yubiquant.engine.portfolio;

import com.yubiquant.engine.trace.CalculationTrace;

import java.math.BigDecimal;
import java.util.List;
import java.util.Map;

/** Auditable result of a portfolio optimization run. */
public record OptimizationResult(
        OptimalityStatus status,
        OptimizationRequest.Strategy strategy,
        BigDecimal requestedBudget,
        BigDecimal allocatedCapital,
        BigDecimal unallocatedCash,
        double objectiveScore,
        List<AllocationItem> allocations,
        PortfolioAnalyticsEngine.PortfolioAnalyticsReport analytics,
        List<String> bindingConstraints,
        Map<String, Double> constraintSlacks,
        List<RejectedCandidate> rejectedCandidates,
        List<String> infeasibilityReasons,
        CalculationTrace trace
) {
    public enum OptimalityStatus {
        OPTIMAL,
        FEASIBLE,
        INFEASIBLE,
        TIMEOUT,
        FAILED
    }

    public record AllocationItem(
            String instrumentId,
            String bondName,
            String issuerId,
            String rating,
            BigDecimal faceValue,
            BigDecimal marketValue,
            double weightPct,
            double yieldPct,
            double modifiedDuration,
            BigDecimal expectedCreditLoss,
            double objectiveContribution
    ) {}

    public record RejectedCandidate(
            String instrumentId,
            String reason
    ) {}
}
