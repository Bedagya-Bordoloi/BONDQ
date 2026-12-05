package com.yubiquant.engine.scenario;

import com.yubiquant.engine.calendar.HolidayCalendar;
import com.yubiquant.engine.cashflow.CashFlow;
import com.yubiquant.engine.cashflow.CashFlowGenerator;
import com.yubiquant.engine.credit.CreditRating;
import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.instrument.Bond;
import com.yubiquant.engine.portfolio.PortfolioHolding;
import com.yubiquant.engine.pricing.Compounding;
import com.yubiquant.engine.pricing.PriceFromYield;
import com.yubiquant.engine.pricing.PricingContext;
import com.yubiquant.engine.trace.CalculationTrace;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * Unified scenario and stress testing engine separating rate P&L, spread P&L, and credit loss impact.
 */
public final class UnifiedScenarioEngine {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private UnifiedScenarioEngine() {}

    public enum ScenarioType {
        PARALLEL_UP,
        PARALLEL_DOWN,
        STEEPENING,
        FLATTENING,
        BUTTERFLY,
        CREDIT_SPREAD_WIDENING,
        RATING_DOWNGRADE,
        COMBINED_MACRO_STRESS,
        CUSTOM
    }

    public record StressScenario(
            String scenarioId,
            String name,
            ScenarioType type,
            double shortRateShockBps,
            double bellyRateShockBps,
            double longRateShockBps,
            double creditSpreadShockBps,
            double recoveryHaircutPct,
            String defaultedIssuerId
    ) {}

    public record HoldingStressImpact(
            String instrumentId,
            String bondName,
            BigDecimal baseMarketValue,
            BigDecimal stressedMarketValue,
            BigDecimal ratePnl,
            BigDecimal spreadPnl,
            BigDecimal creditLossImpact,
            BigDecimal totalPnl
    ) {}

    public record ScenarioReport(
            String scenarioId,
            String name,
            ScenarioType type,
            BigDecimal basePortfolioValue,
            BigDecimal stressedPortfolioValue,
            BigDecimal totalRatePnl,
            BigDecimal totalSpreadPnl,
            BigDecimal totalCreditLossImpact,
            BigDecimal totalPnl,
            double totalPnlPct,
            List<HoldingStressImpact> holdings
    ) {}

    public static ScenarioReport run(
            List<PortfolioHolding> holdings,
            StressScenario scenario,
            LocalDate asOf,
            HolidayCalendar calendar) {

        BigDecimal baseTotal = BigDecimal.ZERO;
        BigDecimal stressedTotal = BigDecimal.ZERO;
        BigDecimal rateTotal = BigDecimal.ZERO;
        BigDecimal spreadTotal = BigDecimal.ZERO;
        BigDecimal creditTotal = BigDecimal.ZERO;
        List<HoldingStressImpact> items = new ArrayList<>(holdings.size());

        for (PortfolioHolding h : holdings) {
            var inst = h.instrument();
            if (!inst.terms().maturityDate().isAfter(asOf)) continue;

            Bond bond = Bond.of(inst.terms());
            List<CashFlow> flows = CashFlowGenerator.generate(bond, calendar);
            PricingContext ctx = PricingContext.build(inst.terms(), flows, asOf);
            CalculationTrace trace = new CalculationTrace();

            double baseY = h.marketYield();
            BigDecimal scale = h.faceValue().divide(HUNDRED, 10, RoundingMode.HALF_EVEN);
            BigDecimal baseMv = PriceFromYield.price(ctx, baseY, Compounding.PERIODIC, trace)
                    .dirty().multiply(scale).setScale(4, RoundingMode.HALF_EVEN);

            double years = Math.max(0.1, ChronoUnit.DAYS.between(asOf, inst.terms().maturityDate()) / 365.0);
            double rateShockBps = interpolateRateShock(scenario, years);
            double spreadShockBps = CreditRating.fromString(inst.creditRating()) == CreditRating.SOV
                    ? 0.0
                    : scenario.creditSpreadShockBps();

            // Step 1: Rate shock only
            double yAfterRate = Math.max(-0.04, baseY + rateShockBps / 10_000.0);
            BigDecimal mvAfterRate = PriceFromYield.price(ctx, yAfterRate, Compounding.PERIODIC, trace)
                    .dirty().multiply(scale).setScale(4, RoundingMode.HALF_EVEN);
            BigDecimal ratePnl = mvAfterRate.subtract(baseMv);

            // Step 2: Rate + Spread shock
            double yAfterSpread = Math.max(-0.04, yAfterRate + spreadShockBps / 10_000.0);
            BigDecimal mvAfterSpread = PriceFromYield.price(ctx, yAfterSpread, Compounding.PERIODIC, trace)
                    .dirty().multiply(scale).setScale(4, RoundingMode.HALF_EVEN);
            BigDecimal spreadPnl = mvAfterSpread.subtract(mvAfterRate);

            // Step 3: Default / Recovery shock if issuer defaults in scenario
            BigDecimal creditLoss = BigDecimal.ZERO;
            BigDecimal finalMv = mvAfterSpread;
            if (scenario.defaultedIssuerId() != null
                    && scenario.defaultedIssuerId().equalsIgnoreCase(inst.issuerId())) {
                double baseRec = CreditRating.defaultRecoveryRate(CreditRating.fromString(inst.creditRating()));
                double stressedRec = Math.max(0.05, baseRec * (1.0 - scenario.recoveryHaircutPct() / 100.0));
                BigDecimal recoveryMv = h.faceValue().multiply(BigDecimal.valueOf(stressedRec)).setScale(4, RoundingMode.HALF_EVEN);
                creditLoss = recoveryMv.subtract(mvAfterSpread); // negative
                finalMv = recoveryMv;
            }

            BigDecimal totalPnl = finalMv.subtract(baseMv);
            BigDecimal check = ratePnl.add(spreadPnl).add(creditLoss);
            if (totalPnl.subtract(check).abs().compareTo(new BigDecimal("0.01")) > 0) {
                throw new EngineException.InvariantViolationException("Scenario P&L attribution failed to reconcile");
            }

            baseTotal = baseTotal.add(baseMv);
            stressedTotal = stressedTotal.add(finalMv);
            rateTotal = rateTotal.add(ratePnl);
            spreadTotal = spreadTotal.add(spreadPnl);
            creditTotal = creditTotal.add(creditLoss);

            items.add(new HoldingStressImpact(
                    inst.instrumentId(), inst.bondName(),
                    baseMv, finalMv, ratePnl, spreadPnl, creditLoss, totalPnl));
        }

        BigDecimal totalPnl = stressedTotal.subtract(baseTotal);
        double pct = baseTotal.signum() > 0
                ? totalPnl.divide(baseTotal, 8, RoundingMode.HALF_EVEN).doubleValue() * 100.0
                : 0.0;

        return new ScenarioReport(
                scenario.scenarioId(), scenario.name(), scenario.type(),
                baseTotal, stressedTotal, rateTotal, spreadTotal, creditTotal, totalPnl,
                Math.round(pct * 10000.0) / 10000.0, items);
    }

    private static double interpolateRateShock(StressScenario s, double years) {
        if (years <= 2.0) return s.shortRateShockBps();
        if (years <= 7.0) {
            double w = (years - 2.0) / 5.0;
            return s.shortRateShockBps() + w * (s.bellyRateShockBps() - s.shortRateShockBps());
        }
        if (years <= 15.0) {
            double w = (years - 7.0) / 8.0;
            return s.bellyRateShockBps() + w * (s.longRateShockBps() - s.bellyRateShockBps());
        }
        return s.longRateShockBps();
    }
}
