package com.yubiquant.engine.portfolio;

import com.yubiquant.engine.credit.CreditRating;
import com.yubiquant.engine.instrument.InstrumentMaster;
import com.yubiquant.engine.lifecycle.TaxProfile;

import java.math.BigDecimal;
import java.util.List;

/**
 * Structured investor profile separating stated risk tolerance from objective risk capacity.
 */
public record InvestorProfile(
        String investorId,
        BigDecimal investmentAmount,
        double horizonYears,
        BigDecimal annualIncomeRequirement,
        InstrumentMaster.LiquidityTier liquidityRequirement,
        RiskLevel riskTolerance,
        RiskLevel riskCapacity,
        CreditRating minCreditRating,
        double targetDurationMin,
        double targetDurationMax,
        String preferredCurrency,
        List<String> excludedSectors,
        double targetReturnPct,
        TaxProfile taxProfile
) {
    public enum RiskLevel {
        CONSERVATIVE(1),
        MODERATE(2),
        AGGRESSIVE(3);

        private final int rank;
        RiskLevel(int rank) { this.rank = rank; }
        public int rank() { return rank; }
    }

    public InvestorProfile {
        if (investmentAmount == null || investmentAmount.signum() <= 0) {
            throw new IllegalArgumentException("investmentAmount must be positive");
        }
        horizonYears = horizonYears <= 0 ? 5.0 : horizonYears;
        annualIncomeRequirement = annualIncomeRequirement == null ? BigDecimal.ZERO : annualIncomeRequirement;
        liquidityRequirement = liquidityRequirement == null ? InstrumentMaster.LiquidityTier.MEDIUM : liquidityRequirement;
        riskTolerance = riskTolerance == null ? RiskLevel.MODERATE : riskTolerance;
        riskCapacity = riskCapacity == null ? RiskLevel.MODERATE : riskCapacity;
        minCreditRating = minCreditRating == null ? CreditRating.AA_MINUS : minCreditRating;
        preferredCurrency = (preferredCurrency == null || preferredCurrency.isBlank()) ? "INR" : preferredCurrency.toUpperCase();
        excludedSectors = excludedSectors == null ? List.of() : List.copyOf(excludedSectors);
        taxProfile = taxProfile == null ? TaxProfile.defaultIndianResident30Pct() : taxProfile;
    }

    /** Effective risk budget is capped by the minimum of riskTolerance and riskCapacity. */
    public RiskLevel effectiveRiskBudget() {
        return riskTolerance.rank() <= riskCapacity.rank() ? riskTolerance : riskCapacity;
    }

    public boolean hasRiskCapacityMismatch() {
        return riskTolerance.rank() > riskCapacity.rank();
    }
}
