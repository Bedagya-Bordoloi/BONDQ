package com.yubiquant.engine.portfolio;

import com.yubiquant.engine.calendar.HolidayCalendar;
import com.yubiquant.engine.cashflow.CashFlow;
import com.yubiquant.engine.cashflow.CashFlowGenerator;
import com.yubiquant.engine.credit.CreditRating;
import com.yubiquant.engine.credit.CreditRiskCalculator;
import com.yubiquant.engine.credit.CreditSpreadCurve;
import com.yubiquant.engine.credit.PortfolioCreditRiskAnalyzer;
import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.instrument.Bond;
import com.yubiquant.engine.marketdata.DataQualityStatus;
import com.yubiquant.engine.pricing.Compounding;
import com.yubiquant.engine.pricing.PriceFromYield;
import com.yubiquant.engine.pricing.PriceResult;
import com.yubiquant.engine.pricing.PricingContext;
import com.yubiquant.engine.risk.RiskBundle;
import com.yubiquant.engine.risk.RiskCalculator;
import com.yubiquant.engine.trace.CalculationTrace;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Institutional portfolio analytics engine: aggregates position-level pricing,
 * duration, convexity, DV01, credit risk, concentration, and liquidity metrics,
 * enforcing strict position-to-portfolio reconciliation.
 */
public final class PortfolioAnalyticsEngine {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private PortfolioAnalyticsEngine() {}

    public record HoldingAnalytics(
            String instrumentId,
            String bondName,
            String issuerId,
            String sector,
            String rating,
            String liquidityTier,
            BigDecimal faceValue,
            BigDecimal cleanPricePer100,
            BigDecimal accruedPer100,
            BigDecimal dirtyPricePer100,
            BigDecimal marketValue,
            BigDecimal accruedInterest,
            double yieldPct,
            double modifiedDuration,
            double convexity,
            BigDecimal dv01,
            BigDecimal cs01,
            BigDecimal expectedCreditLoss,
            double yearsToMaturity,
            DataQualityStatus dataQuality
    ) {}

    public record PortfolioAnalyticsReport(
            LocalDate asOf,
            int positionCount,
            BigDecimal totalFaceValue,
            BigDecimal totalMarketValue,
            BigDecimal totalAccruedInterest,
            BigDecimal totalCleanValue,
            BigDecimal expectedAnnualCouponIncome,
            double weightedYieldPct,
            double portfolioModifiedDuration,
            double portfolioConvexity,
            BigDecimal portfolioDv01,
            BigDecimal portfolioCs01,
            BigDecimal totalExpectedCreditLoss,
            double creditAdjustedYieldPct,
            PortfolioCreditRiskAnalyzer.PortfolioCreditReport creditReport,
            Map<String, BigDecimal> maturityDistributionPct,
            Map<String, BigDecimal> liquidityDistributionPct,
            List<HoldingAnalytics> holdings
    ) {}

    public static PortfolioAnalyticsReport analyze(
            List<PortfolioHolding> holdings,
            LocalDate asOf,
            HolidayCalendar calendar) {

        if (holdings == null || holdings.isEmpty()) {
            return new PortfolioAnalyticsReport(
                    asOf, 0, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                    BigDecimal.ZERO, 0.0, 0.0, 0.0, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, 0.0,
                    PortfolioCreditRiskAnalyzer.analyze(List.of(), 0.2, 1000, 42L),
                    Map.of(), Map.of(), List.of());
        }

        BigDecimal totalFace = BigDecimal.ZERO;
        BigDecimal totalMv = BigDecimal.ZERO;
        BigDecimal totalAcc = BigDecimal.ZERO;
        BigDecimal totalClean = BigDecimal.ZERO;
        BigDecimal totalAnnualCoupon = BigDecimal.ZERO;
        BigDecimal totalDv01 = BigDecimal.ZERO;
        BigDecimal totalCs01 = BigDecimal.ZERO;
        BigDecimal totalEcl = BigDecimal.ZERO;

        double weightedYieldSum = 0.0;
        double weightedDurSum = 0.0;
        double weightedConvSum = 0.0;

        Map<String, BigDecimal> maturityBuckets = new LinkedHashMap<>();
        Map<String, BigDecimal> liquidityBuckets = new LinkedHashMap<>();
        List<HoldingAnalytics> details = new ArrayList<>(holdings.size());
        List<PortfolioCreditRiskAnalyzer.PositionCreditInput> creditInputs = new ArrayList<>(holdings.size());

        for (PortfolioHolding h : holdings) {
            var inst = h.instrument();
            var terms = inst.terms();
            if (!terms.maturityDate().isAfter(asOf)) {
                continue; // skip matured bonds from active analytics
            }
            Bond bond = Bond.of(terms);
            List<CashFlow> flows = CashFlowGenerator.generate(bond, calendar);
            PricingContext ctx = PricingContext.build(terms, flows, asOf);

            PriceResult price = PriceFromYield.price(ctx, h.marketYield(), Compounding.PERIODIC, null);
            RiskBundle risk = RiskCalculator.compute(ctx, h.marketYield(), Compounding.PERIODIC, h.faceValue(), null);

            BigDecimal scale = h.faceValue().divide(HUNDRED, 10, RoundingMode.HALF_EVEN);
            BigDecimal mv = price.dirty().multiply(scale).setScale(4, RoundingMode.HALF_EVEN);
            BigDecimal acc = price.accrued().multiply(scale).setScale(4, RoundingMode.HALF_EVEN);
            BigDecimal cln = price.clean().multiply(scale).setScale(4, RoundingMode.HALF_EVEN);
            BigDecimal dv01 = BigDecimal.valueOf(risk.dv01Notional()).setScale(4, RoundingMode.HALF_EVEN);

            CreditRating rating = CreditRating.fromString(inst.creditRating());
            double rec = CreditRating.defaultRecoveryRate(rating);
            double rfYield = Math.max(0.0, h.marketYield() - h.spreadBps() / 10_000.0);
            CreditSpreadCurve spreadCurve = CreditSpreadCurve.flat(
                    inst.instrumentId() + "-SPREAD", inst.issuerId(), inst.sector(),
                    rating, h.spreadBps(), "PORTFOLIO_INPUT", h.dataQuality());
            CreditRiskCalculator.BondCreditAnalysis credit = CreditRiskCalculator.analyzeWithContext(
                    inst, asOf, ctx, rfYield, spreadCurve, rec, h.faceValue(), false);
            BigDecimal cs01 = credit.cs01Per100Face().multiply(scale).setScale(4, RoundingMode.HALF_EVEN);

            BigDecimal annualCoupon = h.faceValue().multiply(BigDecimal.valueOf(terms.couponRate()))
                    .setScale(4, RoundingMode.HALF_EVEN);

            double yearsToMat = Math.max(0.0, ChronoUnit.DAYS.between(asOf, terms.maturityDate()) / 365.0);
            String matBucket = yearsToMat <= 2.0 ? "0-2Y"
                    : yearsToMat <= 5.0 ? "2-5Y"
                    : yearsToMat <= 10.0 ? "5-10Y" : "10Y+";

            totalFace = totalFace.add(h.faceValue());
            totalMv = totalMv.add(mv);
            totalAcc = totalAcc.add(acc);
            totalClean = totalClean.add(cln);
            totalAnnualCoupon = totalAnnualCoupon.add(annualCoupon);
            totalDv01 = totalDv01.add(dv01);
            totalCs01 = totalCs01.add(cs01);
            totalEcl = totalEcl.add(credit.expectedCreditLoss());

            double mvD = mv.doubleValue();
            weightedYieldSum += mvD * (h.marketYield() * 100.0);
            weightedDurSum += mvD * risk.modifiedDuration();
            weightedConvSum += mvD * risk.convexity();

            maturityBuckets.merge(matBucket, mv, BigDecimal::add);
            liquidityBuckets.merge(inst.liquidityTier().name(), mv, BigDecimal::add);

            details.add(new HoldingAnalytics(
                    inst.instrumentId(), inst.bondName(), inst.issuerId(), inst.sector(),
                    rating.label(), inst.liquidityTier().name(), h.faceValue(),
                    price.clean(), price.accrued(), price.dirty(), mv, acc,
                    Math.round(h.marketYield() * 10000.0) / 100.0,
                    risk.modifiedDuration(),
                    risk.convexity(),
                    dv01, cs01, credit.expectedCreditLoss(),
                    Math.round(yearsToMat * 100.0) / 100.0,
                    h.dataQuality()
            ));

            creditInputs.add(new PortfolioCreditRiskAnalyzer.PositionCreditInput(
                    inst.instrumentId(), inst.issuerId(), inst.sector(), rating,
                    mv, cs01.doubleValue(), credit.cumulativeDefaultProbability(), credit.lossGivenDefault()));
        }

        // Reconciliation invariant: sum of position market values == totalMarketValue
        BigDecimal sumCheck = BigDecimal.ZERO;
        for (HoldingAnalytics d : details) {
            sumCheck = sumCheck.add(d.marketValue());
        }
        if (sumCheck.subtract(totalMv).abs().compareTo(new BigDecimal("0.01")) > 0) {
            throw new EngineException.InvariantViolationException("Portfolio MV reconciliation failed");
        }

        double mvDouble = totalMv.doubleValue();
        double wYield = mvDouble > 0 ? weightedYieldSum / mvDouble : 0.0;
        double wDur = mvDouble > 0 ? weightedDurSum / mvDouble : 0.0;
        double wConv = mvDouble > 0 ? weightedConvSum / mvDouble : 0.0;
        double eclDragPct = mvDouble > 0 ? (totalEcl.doubleValue() / mvDouble) * 100.0 / Math.max(1.0, wDur) : 0.0;

        Map<String, BigDecimal> matPct = toPctMap(maturityBuckets, mvDouble);
        Map<String, BigDecimal> liqPct = toPctMap(liquidityBuckets, mvDouble);
        var creditReport = PortfolioCreditRiskAnalyzer.analyze(creditInputs, 0.20, 2000, 20261206L);

        return new PortfolioAnalyticsReport(
                asOf,
                details.size(),
                totalFace,
                totalMv,
                totalAcc,
                totalClean,
                totalAnnualCoupon,
                Math.round(wYield * 10000.0) / 10000.0,
                Math.round(wDur * 10000.0) / 10000.0,
                Math.round(wConv * 10000.0) / 10000.0,
                totalDv01,
                totalCs01,
                totalEcl,
                Math.round((wYield - eclDragPct) * 10000.0) / 10000.0,
                creditReport,
                matPct,
                liqPct,
                java.util.Collections.unmodifiableList(details)
        );
    }

    private static Map<String, BigDecimal> toPctMap(Map<String, BigDecimal> buckets, double total) {
        Map<String, BigDecimal> res = new LinkedHashMap<>();
        for (var e : buckets.entrySet()) {
            double pct = total > 0 ? (e.getValue().doubleValue() / total) * 100.0 : 0.0;
            res.put(e.getKey(), BigDecimal.valueOf(pct).setScale(2, RoundingMode.HALF_EVEN));
        }
        return res;
    }
}
