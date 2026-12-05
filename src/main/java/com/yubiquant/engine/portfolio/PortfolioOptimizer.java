package com.yubiquant.engine.portfolio;

import com.yubiquant.engine.calendar.HolidayCalendar;
import com.yubiquant.engine.cashflow.CashFlow;
import com.yubiquant.engine.cashflow.CashFlowGenerator;
import com.yubiquant.engine.credit.CreditRating;
import com.yubiquant.engine.credit.CreditRiskCalculator;
import com.yubiquant.engine.credit.CreditSpreadCurve;
import com.yubiquant.engine.instrument.Bond;
import com.yubiquant.engine.instrument.InstrumentMaster;
import com.yubiquant.engine.pricing.Compounding;
import com.yubiquant.engine.pricing.PriceFromYield;
import com.yubiquant.engine.pricing.PriceResult;
import com.yubiquant.engine.pricing.PricingContext;
import com.yubiquant.engine.risk.RiskBundle;
import com.yubiquant.engine.risk.RiskCalculator;
import com.yubiquant.engine.trace.CalculationTrace;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Lot-aware, discrete constrained portfolio optimizer supporting institutional
 * fixed-income strategies (Bullet, Barbell, Ladder, Duration-Matching, Income, Capital Preservation).
 */
public final class PortfolioOptimizer {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);

    private PortfolioOptimizer() {}

    private record ScoredCandidate(
            OptimizationRequest.CandidateBond candidate,
            BigDecimal dirtyPer100,
            BigDecimal lotCost,
            BigDecimal lotFace,
            double yieldPct,
            double duration,
            double yearsToMat,
            double eclRatio,
            double score
    ) {}

    public static OptimizationResult optimize(OptimizationRequest req, HolidayCalendar calendar) {
        long startMs = System.currentTimeMillis();
        CalculationTrace trace = new CalculationTrace()
                .add("strategy", req.strategy().name())
                .add("budget", req.budget().toPlainString())
                .add("universeSize", String.valueOf(req.universe().size()));

        List<OptimizationResult.RejectedCandidate> rejected = new ArrayList<>();
        List<ScoredCandidate> eligible = new ArrayList<>();

        double targetDurMid = 0.5 * (req.minDurationYears() + req.maxDurationYears());

        for (OptimizationRequest.CandidateBond cb : req.universe()) {
            InstrumentMaster inst = cb.instrument();
            if (!inst.terms().maturityDate().isAfter(req.asOf())) {
                rejected.add(new OptimizationResult.RejectedCandidate(inst.instrumentId(), "Already matured as of " + req.asOf()));
                continue;
            }
            if (!inst.currency().equalsIgnoreCase(req.requiredCurrency())) {
                rejected.add(new OptimizationResult.RejectedCandidate(inst.instrumentId(), "Currency mismatch: " + inst.currency()));
                continue;
            }
            if (req.excludedSectors().stream().anyMatch(s -> s.equalsIgnoreCase(inst.sector()))) {
                rejected.add(new OptimizationResult.RejectedCandidate(inst.instrumentId(), "Sector excluded: " + inst.sector()));
                continue;
            }
            CreditRating rating = CreditRating.fromString(inst.creditRating());
            if (rating.rank() > req.minCreditRating().rank()) {
                rejected.add(new OptimizationResult.RejectedCandidate(inst.instrumentId(),
                        "Rating " + rating.label() + " below floor " + req.minCreditRating().label()));
                continue;
            }
            if (inst.liquidityTier().ordinal() > req.minLiquidityTier().ordinal()) {
                rejected.add(new OptimizationResult.RejectedCandidate(inst.instrumentId(),
                        "Liquidity " + inst.liquidityTier() + " below minimum " + req.minLiquidityTier()));
                continue;
            }
            double yearsToMat = ChronoUnit.DAYS.between(req.asOf(), inst.terms().maturityDate()) / 365.0;
            if (yearsToMat > req.maxMaturityYears()) {
                rejected.add(new OptimizationResult.RejectedCandidate(inst.instrumentId(),
                        String.format("Maturity %.2fy exceeds limit %.2fy", yearsToMat, req.maxMaturityYears())));
                continue;
            }

            Bond bond = Bond.of(inst.terms());
            List<CashFlow> flows = CashFlowGenerator.generate(bond, calendar);
            PricingContext ctx = PricingContext.build(inst.terms(), flows, req.asOf());
            PriceResult price = PriceFromYield.price(ctx, cb.marketYield(), Compounding.PERIODIC, trace);
            RiskBundle risk = RiskCalculator.compute(ctx, cb.marketYield(), Compounding.PERIODIC, inst.minimumLotSize(), trace);

            BigDecimal lotFace = inst.minimumLotSize();
            BigDecimal lotCost = price.dirty().multiply(lotFace).divide(HUNDRED, 4, RoundingMode.HALF_EVEN);
            if (lotCost.compareTo(req.budget()) > 0) {
                rejected.add(new OptimizationResult.RejectedCandidate(inst.instrumentId(),
                        "Minimum lot cost " + lotCost + " exceeds total budget " + req.budget()));
                continue;
            }

            double rec = CreditRating.defaultRecoveryRate(rating);
            double rfYield = Math.max(0.0, cb.marketYield() - cb.spreadBps() / 10_000.0);
            CreditSpreadCurve sc = CreditSpreadCurve.flat(
                    inst.instrumentId() + "-OPT", inst.issuerId(), inst.sector(), rating,
                    cb.spreadBps(), "OPTIMIZER", cb.dataQuality());
            var credit = CreditRiskCalculator.analyze(inst, req.asOf(), rfYield, sc, rec, lotFace, calendar);
            double eclRatio = lotCost.signum() > 0 ? credit.expectedCreditLoss().doubleValue() / lotCost.doubleValue() : 0.0;
            double dur = risk.modifiedDuration();
            double yPct = cb.marketYield() * 100.0;

            double score = scoreCandidate(req.strategy(), yPct, dur, targetDurMid, eclRatio, rating, inst.liquidityTier(), yearsToMat);
            eligible.add(new ScoredCandidate(cb, price.dirty(), lotCost, lotFace, yPct, dur, yearsToMat, eclRatio, score));
        }

        if (eligible.isEmpty()) {
            return new OptimizationResult(
                    OptimizationResult.OptimalityStatus.INFEASIBLE,
                    req.strategy(), req.budget(), BigDecimal.ZERO, req.budget(), 0.0,
                    List.of(), PortfolioAnalyticsEngine.analyze(List.of(), req.asOf(), calendar),
                    List.of(), Map.of(), rejected,
                    List.of("No eligible instruments satisfy all filter constraints and minimum lot sizes."),
                    trace);
        }

        eligible.sort(Comparator.comparingDouble(ScoredCandidate::score).reversed());

        // Discrete lot-by-lot greedy allocation respecting issuer, sector, and budget caps
        Map<String, Integer> lotsByInst = new LinkedHashMap<>();
        Map<String, BigDecimal> mvByIssuer = new LinkedHashMap<>();
        Map<String, BigDecimal> mvBySector = new LinkedHashMap<>();
        BigDecimal remaining = req.budget();
        BigDecimal maxIssuerMv = req.budget().multiply(BigDecimal.valueOf(req.maxIssuerConcentrationPct() / 100.0));
        BigDecimal maxSectorMv = req.budget().multiply(BigDecimal.valueOf(req.maxSectorConcentrationPct() / 100.0));

        boolean addedAny;
        int iter = 0;
        do {
            if (System.currentTimeMillis() - startMs > req.timeoutMillis()) {
                return buildTimedOutResult(req, trace, rejected);
            }
            addedAny = false;
            for (ScoredCandidate sc : eligible) {
                if (sc.lotCost().compareTo(remaining) > 0) continue;
                String iss = sc.candidate().instrument().issuerId();
                String sec = sc.candidate().instrument().sector();
                BigDecimal curIss = mvByIssuer.getOrDefault(iss, BigDecimal.ZERO);
                BigDecimal curSec = mvBySector.getOrDefault(sec, BigDecimal.ZERO);
                if (curIss.add(sc.lotCost()).compareTo(maxIssuerMv) > 0) continue;
                if (curSec.add(sc.lotCost()).compareTo(maxSectorMv) > 0) continue;

                // For ladder strategy, encourage spreading across instruments before doubling up
                if (req.strategy() == OptimizationRequest.Strategy.LADDER && iter == 0
                        && lotsByInst.containsKey(sc.candidate().instrument().instrumentId())) {
                    continue;
                }

                lotsByInst.merge(sc.candidate().instrument().instrumentId(), 1, Integer::sum);
                mvByIssuer.put(iss, curIss.add(sc.lotCost()));
                mvBySector.put(sec, curSec.add(sc.lotCost()));
                remaining = remaining.subtract(sc.lotCost());
                addedAny = true;
                if (req.strategy() != OptimizationRequest.Strategy.LADDER) {
                    // Round-robin pass for diversification
                    continue;
                }
            }
            iter++;
        } while (addedAny && iter < 500);

        if (lotsByInst.isEmpty()) {
            return new OptimizationResult(
                    OptimizationResult.OptimalityStatus.INFEASIBLE,
                    req.strategy(), req.budget(), BigDecimal.ZERO, req.budget(), 0.0,
                    List.of(), PortfolioAnalyticsEngine.analyze(List.of(), req.asOf(), calendar),
                    List.of(), Map.of(), rejected,
                    List.of("Issuer/sector concentration caps prevent allocating even one minimum lot."),
                    trace);
        }

        List<PortfolioHolding> holdings = new ArrayList<>();
        Map<String, ScoredCandidate> byId = new LinkedHashMap<>();
        for (ScoredCandidate sc : eligible) {
            byId.put(sc.candidate().instrument().instrumentId(), sc);
        }
        for (var e : lotsByInst.entrySet()) {
            ScoredCandidate sc = byId.get(e.getKey());
            BigDecimal totalFace = sc.lotFace().multiply(BigDecimal.valueOf(e.getValue()));
            holdings.add(new PortfolioHolding(
                    sc.candidate().instrument(), totalFace,
                    sc.candidate().marketYield(), sc.candidate().spreadBps(),
                    sc.candidate().dataQuality()));
        }

        var analytics = PortfolioAnalyticsEngine.analyze(holdings, req.asOf(), calendar);

        List<String> infeas = new ArrayList<>();
        List<String> binding = new ArrayList<>();
        Map<String, Double> slacks = new LinkedHashMap<>();

        double dur = analytics.portfolioModifiedDuration();
        slacks.put("durationMinSlack", dur - req.minDurationYears());
        slacks.put("durationMaxSlack", req.maxDurationYears() - dur);
        slacks.put("dv01Slack", req.maxDv01Total() - analytics.portfolioDv01().doubleValue());
        slacks.put("issuerCapSlackPct", req.maxIssuerConcentrationPct() - analytics.creditReport().maxIssuerConcentrationPct());
        slacks.put("budgetUnallocated", remaining.doubleValue());

        if (dur < req.minDurationYears() || dur > req.maxDurationYears()) {
            infeas.add(String.format("Portfolio duration %.2f outside [%.2f, %.2f]", dur, req.minDurationYears(), req.maxDurationYears()));
        }
        if (analytics.portfolioDv01().doubleValue() > req.maxDv01Total()) {
            infeas.add(String.format("Portfolio DV01 %.2f exceeds limit %.2f", analytics.portfolioDv01().doubleValue(), req.maxDv01Total()));
        }
        if (analytics.creditReport().maxIssuerConcentrationPct() >= req.maxIssuerConcentrationPct() - 2.0) {
            binding.add("Issuer concentration cap (" + req.maxIssuerConcentrationPct() + "%)");
        }
        if (remaining.compareTo(req.budget().multiply(new BigDecimal("0.05"))) < 0) {
            binding.add("Investment budget utilization (>95%)");
        }

        OptimizationResult.OptimalityStatus status = infeas.isEmpty()
                ? OptimizationResult.OptimalityStatus.FEASIBLE
                : OptimizationResult.OptimalityStatus.INFEASIBLE;
        if (status == OptimizationResult.OptimalityStatus.FEASIBLE && remaining.compareTo(req.budget().multiply(new BigDecimal("0.10"))) <= 0) {
            status = OptimizationResult.OptimalityStatus.OPTIMAL;
        }

        double totalMv = analytics.totalMarketValue().doubleValue();
        double totalObj = 0.0;
        List<OptimizationResult.AllocationItem> items = new ArrayList<>();
        for (var ha : analytics.holdings()) {
            ScoredCandidate sc = byId.get(ha.instrumentId());
            double w = totalMv > 0 ? (ha.marketValue().doubleValue() / totalMv) * 100.0 : 0.0;
            double contrib = (w / 100.0) * sc.score();
            totalObj += contrib;
            items.add(new OptimizationResult.AllocationItem(
                    ha.instrumentId(), ha.bondName(), ha.issuerId(), ha.rating(),
                    ha.faceValue(), ha.marketValue(),
                    Math.round(w * 100.0) / 100.0,
                    ha.yieldPct(), ha.modifiedDuration(), ha.expectedCreditLoss(),
                    Math.round(contrib * 10000.0) / 10000.0));
        }

        trace.add("status", status.name())
                .add("allocatedCapital", analytics.totalMarketValue().toPlainString())
                .add("objectiveScore", String.format("%.4f", totalObj));

        return new OptimizationResult(
                status, req.strategy(), req.budget(),
                analytics.totalMarketValue(), remaining,
                Math.round(totalObj * 10000.0) / 10000.0,
                items, analytics, binding, slacks, rejected, infeas, trace);
    }

    private static double scoreCandidate(
            OptimizationRequest.Strategy strategy,
            double yieldPct,
            double duration,
            double targetDurMid,
            double eclRatio,
            CreditRating rating,
            InstrumentMaster.LiquidityTier liq,
            double yearsToMat) {
        double creditPenalty = eclRatio * 100.0 * 2.0 + rating.rank() * 0.15;
        double liqBonus = (3 - liq.ordinal()) * 0.25;
        return switch (strategy) {
            case INCOME_ORIENTED -> yieldPct - 0.5 * creditPenalty;
            case CAPITAL_PRESERVATION -> (10.0 - rating.rank()) + liqBonus - 0.2 * duration - creditPenalty;
            case DURATION_MATCHING, BULLET -> yieldPct - Math.abs(duration - targetDurMid) * 1.5 - creditPenalty;
            case BARBELL -> yieldPct + Math.abs(duration - targetDurMid) * 0.5 - creditPenalty;
            case LADDER -> yieldPct + liqBonus - 0.1 * Math.abs(yearsToMat - targetDurMid) - creditPenalty;
            case CREDIT_CONSTRAINED -> yieldPct - 2.5 * creditPenalty + liqBonus;
        };
    }

    private static OptimizationResult buildTimedOutResult(
            OptimizationRequest req,
            CalculationTrace trace,
            List<OptimizationResult.RejectedCandidate> rejected) {
        return new OptimizationResult(
                OptimizationResult.OptimalityStatus.TIMEOUT,
                req.strategy(), req.budget(), BigDecimal.ZERO, req.budget(), 0.0,
                List.of(), PortfolioAnalyticsEngine.analyze(List.of(), req.asOf(), com.yubiquant.engine.calendar.WeekendOnlyCalendar.INSTANCE),
                List.of(), Map.of(), rejected,
                List.of("Optimization exceeded timeout of " + req.timeoutMillis() + " ms."), trace);
    }
}
