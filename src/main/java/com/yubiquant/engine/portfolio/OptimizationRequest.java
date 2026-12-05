package com.yubiquant.engine.portfolio;

import com.yubiquant.engine.credit.CreditRating;
import com.yubiquant.engine.instrument.InstrumentMaster;
import com.yubiquant.engine.marketdata.DataQualityStatus;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/** Constrained, lot-aware portfolio optimization request. */
public record OptimizationRequest(
        LocalDate asOf,
        Strategy strategy,
        BigDecimal budget,
        double minDurationYears,
        double maxDurationYears,
        double maxDv01Total,
        double maxMaturityYears,
        CreditRating minCreditRating,
        double maxIssuerConcentrationPct,
        double maxSectorConcentrationPct,
        InstrumentMaster.LiquidityTier minLiquidityTier,
        String requiredCurrency,
        List<String> excludedSectors,
        long timeoutMillis,
        List<CandidateBond> universe
) {
    public enum Strategy {
        BULLET,
        BARBELL,
        LADDER,
        DURATION_MATCHING,
        INCOME_ORIENTED,
        CAPITAL_PRESERVATION,
        CREDIT_CONSTRAINED
    }

    public record CandidateBond(
            InstrumentMaster instrument,
            double marketYield,
            double spreadBps,
            DataQualityStatus dataQuality
    ) {}

    public OptimizationRequest {
        if (budget == null || budget.signum() <= 0) {
            throw new IllegalArgumentException("budget must be positive");
        }
        asOf = asOf == null ? LocalDate.now() : asOf;
        strategy = strategy == null ? Strategy.CAPITAL_PRESERVATION : strategy;
        minCreditRating = minCreditRating == null ? CreditRating.AA_MINUS : minCreditRating;
        maxIssuerConcentrationPct = maxIssuerConcentrationPct <= 0 ? 40.0 : maxIssuerConcentrationPct;
        maxSectorConcentrationPct = maxSectorConcentrationPct <= 0 ? 60.0 : maxSectorConcentrationPct;
        maxMaturityYears = maxMaturityYears <= 0 ? 30.0 : maxMaturityYears;
        maxDurationYears = maxDurationYears <= 0 ? 15.0 : maxDurationYears;
        maxDv01Total = maxDv01Total <= 0 ? Double.MAX_VALUE : maxDv01Total;
        minLiquidityTier = minLiquidityTier == null ? InstrumentMaster.LiquidityTier.LOW : minLiquidityTier;
        requiredCurrency = (requiredCurrency == null || requiredCurrency.isBlank()) ? "INR" : requiredCurrency.toUpperCase();
        excludedSectors = excludedSectors == null ? List.of() : List.copyOf(excludedSectors);
        timeoutMillis = timeoutMillis <= 0 ? 5000L : timeoutMillis;
        universe = universe == null ? List.of() : List.copyOf(universe);
    }
}
