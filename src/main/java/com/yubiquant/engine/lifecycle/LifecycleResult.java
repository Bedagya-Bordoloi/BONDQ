package com.yubiquant.engine.lifecycle;

import com.yubiquant.engine.trace.CalculationTrace;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Complete, auditable output of an investment lifecycle simulation. */
public record LifecycleResult(
        String instrumentId,
        LocalDate purchaseDate,
        LocalDate exitDate,
        LifecycleRequest.ExitMode exitMode,
        String exitValuationSource,
        BigDecimal faceValuePurchased,
        EntrySummary entry,
        ExitSummary exit,
        ReturnDecomposition returns,
        TaxBreakdown tax,
        XirrSolver.XirrResult xirr,
        List<LifecycleEvent> timeline,
        List<String> modelRiskWarnings,
        CalculationTrace trace
) {
    public record EntrySummary(
            BigDecimal cleanPricePer100,
            BigDecimal accruedInterestPer100,
            BigDecimal dirtyPricePer100,
            BigDecimal impliedEntryYield,
            BigDecimal settlementAmount,
            TransactionCosts.CostBreakdown charges,
            BigDecimal totalAcquisitionCost
    ) {}

    public record ExitSummary(
            BigDecimal cleanPricePer100,
            BigDecimal accruedInterestPer100,
            BigDecimal dirtyPricePer100,
            BigDecimal impliedExitYield,
            BigDecimal grossExitAmount,
            TransactionCosts.CostBreakdown charges,
            BigDecimal netExitProceeds
    ) {}

    public record ReturnDecomposition(
            BigDecimal couponIncome,
            BigDecimal reinvestmentIncome,
            BigDecimal capitalGainLoss,
            BigDecimal grossProfit,
            BigDecimal totalTransactionCosts,
            BigDecimal totalTax,
            BigDecimal netProfit,
            BigDecimal holdingPeriodReturnPct,
            BigDecimal annualizedReturnPct,
            BigDecimal netInvestorReturnPct
    ) {}

    public record LifecycleEvent(
            LocalDate date,
            String eventType,
            BigDecimal grossAmount,
            BigDecimal reinvestmentEarned,
            BigDecimal netCashflow,
            String status
    ) {}
}
