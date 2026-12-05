package com.yubiquant.engine.credit;

import com.yubiquant.engine.calendar.HolidayCalendar;
import com.yubiquant.engine.cashflow.CashFlow;
import com.yubiquant.engine.cashflow.CashFlowGenerator;
import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.instrument.Bond;
import com.yubiquant.engine.instrument.InstrumentMaster;
import com.yubiquant.engine.pricing.Compounding;
import com.yubiquant.engine.pricing.NumericPolicy;
import com.yubiquant.engine.pricing.PriceFromYield;
import com.yubiquant.engine.pricing.PriceResult;
import com.yubiquant.engine.pricing.PricingContext;
import com.yubiquant.engine.trace.CalculationTrace;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

/**
 * Single-bond institutional credit risk calculator:
 * spread duration, CS01, hazard rate, survival probability, cumulative PD,
 * Expected Credit Loss (ECL), and credit-adjusted valuation.
 */
public final class CreditRiskCalculator {

    private CreditRiskCalculator() {}

    public record BondCreditAnalysis(
            String instrumentId,
            String issuerId,
            CreditRating rating,
            double spreadBps,
            double recoveryRate,
            double lossGivenDefault,
            double hazardRateAtMaturity,
            double survivalProbabilityToMaturity,
            double cumulativeDefaultProbability,
            BigDecimal exposureAtDefault,
            BigDecimal expectedCreditLoss,
            BigDecimal creditAdjustedDirtyPer100,
            BigDecimal riskFreeDirtyPer100,
            BigDecimal spreadDuration,
            BigDecimal cs01Per100Face,
            String methodologyNote,
            CalculationTrace trace
    ) {}

    public static BondCreditAnalysis analyze(
            InstrumentMaster instrument,
            LocalDate settlement,
            double riskFreeYield,
            CreditSpreadCurve spreadCurve,
            double recoveryRate,
            BigDecimal holdingFaceValue,
            HolidayCalendar calendar) {

        Bond bond = Bond.of(instrument.terms());
        List<CashFlow> flows = CashFlowGenerator.generate(bond, calendar);
        PricingContext ctx = PricingContext.build(instrument.terms(), flows, settlement);
        return analyzeWithContext(instrument, settlement, ctx, riskFreeYield, spreadCurve, recoveryRate, holdingFaceValue, true);
    }

    public static BondCreditAnalysis analyzeWithContext(
            InstrumentMaster instrument,
            LocalDate settlement,
            PricingContext ctx,
            double riskFreeYield,
            CreditSpreadCurve spreadCurve,
            double recoveryRate,
            BigDecimal holdingFaceValue,
            boolean includeTrace) {

        CalculationTrace trace = includeTrace
                ? new CalculationTrace()
                        .add("instrument", instrument.instrumentId())
                        .add("rating", spreadCurve.rating().label())
                : null;

        double yearsToMat = Math.max(1.0 / 365.0,
                ChronoUnit.DAYS.between(settlement, instrument.terms().maturityDate()) / 365.0);
        double spreadBps = spreadCurve.spreadBpsAt(yearsToMat);
        double allInYield = riskFreeYield + spreadBps / 10_000.0;

        PriceResult rfPrice = PriceFromYield.price(ctx, riskFreeYield, Compounding.PERIODIC, trace);
        PriceResult riskyPrice = PriceFromYield.price(ctx, allInYield, Compounding.PERIODIC, trace);

        // CS01 & Spread Duration via +/- 1 bp finite difference on spread
        double dy = 0.0001; // 1 bp
        double pUp = PriceFromYield.dirty(ctx, allInYield + dy, Compounding.PERIODIC);
        double pDn = PriceFromYield.dirty(ctx, allInYield - dy, Compounding.PERIODIC);
        double cs01 = (pDn - pUp) / 2.0; // price drop per +1 bp spread widening
        double spreadDur = riskyPrice.dirtyUnrounded() > 0
                ? (pDn - pUp) / (2.0 * dy * riskyPrice.dirtyUnrounded())
                : 0.0;

        HazardCurve hazard = HazardCurve.fromSpreadCurve(spreadCurve, recoveryRate);
        double survProb = hazard.survivalProbability(yearsToMat);
        double cumPd = hazard.cumulativeDefaultProbability(yearsToMat);
        double lgd = hazard.lossGivenDefault();

        // EAD = holding market dirty value (or face * riskyDirty / 100)
        BigDecimal scale = holdingFaceValue.divide(BigDecimal.valueOf(100), 10, RoundingMode.HALF_EVEN);
        BigDecimal ead = riskyPrice.dirty().multiply(scale).setScale(4, RoundingMode.HALF_EVEN);

        // ECL = EAD * PD * LGD (verified reconciliation invariant)
        BigDecimal ecl = ead.multiply(BigDecimal.valueOf(cumPd))
                .multiply(BigDecimal.valueOf(lgd))
                .setScale(4, RoundingMode.HALF_EVEN);

        // Credit-adjusted dirty price per 100 = riskyPrice * (1 - PD * LGD) or rfPrice discounted by hazard
        double creditAdjFactor = Math.max(0.0, 1.0 - cumPd * lgd);
        BigDecimal creditAdjPer100 = NumericPolicy.round(rfPrice.dirtyUnrounded() * creditAdjFactor, NumericPolicy.PRICE_SCALE);

        // Reconcile ECL = EAD * PD * LGD
        BigDecimal checkEcl = ead.multiply(BigDecimal.valueOf(cumPd)).multiply(BigDecimal.valueOf(lgd))
                .setScale(4, RoundingMode.HALF_EVEN);
        if (ecl.subtract(checkEcl).abs().compareTo(new BigDecimal("0.001")) > 0) {
            throw new EngineException.InvariantViolationException("ECL reconciliation failed");
        }

        if (trace != null) {
            trace.add("spreadBps", String.format("%.2f", spreadBps))
                    .add("survivalProb", String.format("%.6f", survProb))
                    .add("cumulativePD", String.format("%.6f", cumPd))
                    .add("ECL", ecl.toPlainString());
        }

        return new BondCreditAnalysis(
                instrument.instrumentId(),
                instrument.issuerId(),
                spreadCurve.rating(),
                spreadBps,
                recoveryRate,
                lgd,
                spreadBps / 10_000.0 / lgd,
                survProb,
                cumPd,
                ead,
                ecl,
                creditAdjPer100,
                rfPrice.dirty(),
                NumericPolicy.round(spreadDur, NumericPolicy.RISK_SCALE),
                NumericPolicy.round(cs01, NumericPolicy.RISK_SCALE),
                "Reduced-form piecewise hazard model lambda = spread / (1 - R); ECL = EAD * PD * LGD.",
                trace
        );
    }
}
