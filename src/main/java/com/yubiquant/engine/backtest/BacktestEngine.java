package com.yubiquant.engine.backtest;

import com.yubiquant.engine.calendar.HolidayCalendar;
import com.yubiquant.engine.lifecycle.DatedCashFlow;
import com.yubiquant.engine.lifecycle.XirrSolver;
import com.yubiquant.engine.portfolio.OptimizationRequest;
import com.yubiquant.engine.portfolio.PortfolioAnalyticsEngine;
import com.yubiquant.engine.portfolio.PortfolioHolding;
import com.yubiquant.engine.portfolio.PortfolioOptimizer;
import com.yubiquant.engine.credit.CreditRating;
import com.yubiquant.engine.instrument.InstrumentMaster;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Point-in-time historical backtesting engine.
 * Strict anti-lookahead guarantee: at each rebalance/valuation step t, only market observations
 * with asOf <= t are passed to the optimizer and valuation engine.
 */
public final class BacktestEngine {

    private BacktestEngine() {}

    public enum RebalanceFrequency {
        MONTHLY(1),
        QUARTERLY(3),
        SEMI_ANNUAL(6),
        ANNUAL(12);

        private final int months;
        RebalanceFrequency(int months) { this.months = months; }
        public int months() { return months; }
    }

    public record HistoricalSnapshot(
            LocalDate date,
            Map<String, Double> yieldsByInstrument,
            Map<String, Double> spreadsBpsByInstrument,
            double benchmarkReturnPct
    ) {}

    public record BacktestRequest(
            String backtestId,
            LocalDate startDate,
            LocalDate endDate,
            BigDecimal initialCapital,
            OptimizationRequest.Strategy strategy,
            RebalanceFrequency rebalanceFrequency,
            double transactionCostBps,
            double riskFreeRateAnnualPct,
            List<InstrumentMaster> universe,
            List<HistoricalSnapshot> historicalSeries
    ) {}

    public record BacktestPoint(
            LocalDate date,
            BigDecimal portfolioValue,
            BigDecimal benchmarkValue,
            double periodReturnPct,
            double drawdownPct
    ) {}

    public record BacktestReport(
            String backtestId,
            LocalDate startDate,
            LocalDate endDate,
            int observationPoints,
            BigDecimal initialCapital,
            BigDecimal finalPortfolioValue,
            double totalReturnPct,
            double annualizedReturnPct,
            BigDecimal xirrPct,
            double volatilityAnnualizedPct,
            double maxDrawdownPct,
            double sharpeRatio,
            double sortinoRatio,
            double benchmarkExcessReturnPct,
            BigDecimal totalTransactionCosts,
            boolean sufficientHistory,
            String dataLimitationNote,
            List<BacktestPoint> equityCurve
    ) {}

    public static BacktestReport run(BacktestRequest req, HolidayCalendar calendar) {
        List<HistoricalSnapshot> ordered = req.historicalSeries().stream()
                .filter(s -> !s.date().isBefore(req.startDate()) && !s.date().isAfter(req.endDate()))
                .sorted(java.util.Comparator.comparing(HistoricalSnapshot::date))
                .toList();

        if (ordered.size() < 2) {
            return new BacktestReport(
                    req.backtestId(), req.startDate(), req.endDate(), ordered.size(),
                    req.initialCapital(), req.initialCapital(), 0.0, 0.0, BigDecimal.ZERO,
                    0.0, 0.0, 0.0, 0.0, 0.0, BigDecimal.ZERO, false,
                    "Insufficient point-in-time historical snapshots (< 2) to compute return or risk metrics.",
                    List.of());
        }

        BigDecimal capital = req.initialCapital();
        BigDecimal benchValue = req.initialCapital();
        BigDecimal peak = capital;
        BigDecimal totalTxCost = BigDecimal.ZERO;
        double maxDd = 0.0;

        List<Double> periodReturns = new ArrayList<>();
        List<BacktestPoint> curve = new ArrayList<>();
        List<DatedCashFlow> xirrFlows = new ArrayList<>();
        xirrFlows.add(new DatedCashFlow(ordered.get(0).date(), req.initialCapital().negate(), "INITIAL"));

        List<PortfolioHolding> currentHoldings = List.of();
        LocalDate nextRebalance = ordered.get(0).date();

        for (int i = 0; i < ordered.size(); i++) {
            HistoricalSnapshot snap = ordered.get(i);
            boolean shouldRebalance = (i == 0) || !snap.date().isBefore(nextRebalance);

            if (shouldRebalance) {
                List<OptimizationRequest.CandidateBond> candidates = new ArrayList<>();
                for (InstrumentMaster inst : req.universe()) {
                    Double y = snap.yieldsByInstrument().get(inst.instrumentId());
                    Double sp = snap.spreadsBpsByInstrument().getOrDefault(inst.instrumentId(), 0.0);
                    if (y != null && inst.terms().maturityDate().isAfter(snap.date())) {
                        candidates.add(new OptimizationRequest.CandidateBond(
                                inst, y, sp, com.yubiquant.engine.marketdata.DataQualityStatus.FALLBACK));
                    }
                }
                if (!candidates.isEmpty()) {
                    OptimizationRequest optReq = new OptimizationRequest(
                            snap.date(), req.strategy(), capital,
                            0.5, 15.0, Double.MAX_VALUE, 30.0,
                            CreditRating.BBB_MINUS, 50.0, 100.0,
                            InstrumentMaster.LiquidityTier.LOW, "INR", List.of(), 2000L, candidates);
                    var optRes = PortfolioOptimizer.optimize(optReq, calendar);
                    if (!optRes.allocations().isEmpty()) {
                        BigDecimal tx = capital.multiply(BigDecimal.valueOf(req.transactionCostBps() / 10_000.0))
                                .setScale(4, RoundingMode.HALF_EVEN);
                        totalTxCost = totalTxCost.add(tx);
                        capital = capital.subtract(tx);

                        Map<String, InstrumentMaster> instMap = new java.util.HashMap<>();
                        req.universe().forEach(u -> instMap.put(u.instrumentId(), u));
                        currentHoldings = optRes.allocations().stream()
                                .map(a -> new PortfolioHolding(
                                        instMap.get(a.instrumentId()),
                                        a.faceValue(),
                                        snap.yieldsByInstrument().get(a.instrumentId()),
                                        snap.spreadsBpsByInstrument().getOrDefault(a.instrumentId(), 0.0),
                                        com.yubiquant.engine.marketdata.DataQualityStatus.FALLBACK))
                                .toList();
                    }
                }
                nextRebalance = snap.date().plusMonths(req.rebalanceFrequency().months());
            } else if (!currentHoldings.isEmpty()) {
                // Revalue holdings at point-in-time snap.date() using only snap yields
                List<PortfolioHolding> updated = new ArrayList<>();
                for (PortfolioHolding h : currentHoldings) {
                    Double y = snap.yieldsByInstrument().get(h.instrument().instrumentId());
                    double useY = y != null ? y : h.marketYield();
                    updated.add(new PortfolioHolding(h.instrument(), h.faceValue(), useY, h.spreadBps(), h.dataQuality()));
                }
                var report = PortfolioAnalyticsEngine.analyze(updated, snap.date(), calendar);
                BigDecimal prevCap = capital;
                if (report.totalMarketValue().signum() > 0) {
                    capital = report.totalMarketValue();
                }
                double ret = prevCap.signum() > 0
                        ? capital.subtract(prevCap).divide(prevCap, 8, RoundingMode.HALF_EVEN).doubleValue()
                        : 0.0;
                periodReturns.add(ret);
                currentHoldings = updated;
            }

            benchValue = benchValue.multiply(BigDecimal.valueOf(1.0 + snap.benchmarkReturnPct() / 100.0))
                    .setScale(4, RoundingMode.HALF_EVEN);

            if (capital.compareTo(peak) > 0) {
                peak = capital;
            }
            double dd = peak.signum() > 0
                    ? peak.subtract(capital).divide(peak, 8, RoundingMode.HALF_EVEN).doubleValue() * 100.0
                    : 0.0;
            maxDd = Math.max(maxDd, dd);

            double periodRetPct = periodReturns.isEmpty() ? 0.0 : periodReturns.get(periodReturns.size() - 1) * 100.0;
            curve.add(new BacktestPoint(snap.date(), capital, benchValue,
                    Math.round(periodRetPct * 10000.0) / 10000.0,
                    Math.round(dd * 10000.0) / 10000.0));
        }

        xirrFlows.add(new DatedCashFlow(ordered.get(ordered.size() - 1).date(), capital, "FINAL"));
        var xirr = XirrSolver.solve(xirrFlows);
        BigDecimal xirrPct = xirr.rate() != null
                ? xirr.rate().multiply(BigDecimal.valueOf(100)).setScale(4, RoundingMode.HALF_EVEN)
                : BigDecimal.ZERO;

        double totalRetPct = req.initialCapital().signum() > 0
                ? capital.subtract(req.initialCapital()).divide(req.initialCapital(), 8, RoundingMode.HALF_EVEN).doubleValue() * 100.0
                : 0.0;
        double benchTotalPct = req.initialCapital().signum() > 0
                ? benchValue.subtract(req.initialCapital()).divide(req.initialCapital(), 8, RoundingMode.HALF_EVEN).doubleValue() * 100.0
                : 0.0;

        double years = Math.max(1.0 / 365.0,
                ChronoUnit.DAYS.between(ordered.get(0).date(), ordered.get(ordered.size() - 1).date()) / 365.0);
        double annRetPct = (Math.pow(Math.max(0.01, 1.0 + totalRetPct / 100.0), 1.0 / years) - 1.0) * 100.0;

        double volAnnPct = 0.0;
        double sharpe = 0.0;
        double sortino = 0.0;
        boolean sufficient = periodReturns.size() >= 3;
        if (sufficient) {
            double mean = periodReturns.stream().mapToDouble(Double::doubleValue).average().orElse(0.0);
            double var = periodReturns.stream().mapToDouble(r -> (r - mean) * (r - mean)).sum() / (periodReturns.size() - 1);
            double periodsPerYear = periodReturns.size() / years;
            volAnnPct = Math.sqrt(var * periodsPerYear) * 100.0;
            double downVar = periodReturns.stream().filter(r -> r < 0).mapToDouble(r -> r * r).sum() / periodReturns.size();
            double downVolAnnPct = Math.sqrt(downVar * periodsPerYear) * 100.0;
            sharpe = volAnnPct > 1e-6 ? (annRetPct - req.riskFreeRateAnnualPct()) / volAnnPct : 0.0;
            sortino = downVolAnnPct > 1e-6 ? (annRetPct - req.riskFreeRateAnnualPct()) / downVolAnnPct : 0.0;
        }

        return new BacktestReport(
                req.backtestId(), req.startDate(), req.endDate(), ordered.size(),
                req.initialCapital(), capital,
                Math.round(totalRetPct * 10000.0) / 10000.0,
                Math.round(annRetPct * 10000.0) / 10000.0,
                xirrPct,
                Math.round(volAnnPct * 10000.0) / 10000.0,
                Math.round(maxDd * 10000.0) / 10000.0,
                Math.round(sharpe * 10000.0) / 10000.0,
                Math.round(sortino * 10000.0) / 10000.0,
                Math.round((totalRetPct - benchTotalPct) * 10000.0) / 10000.0,
                totalTxCost,
                sufficient,
                sufficient
                        ? "Point-in-time simulation using explicit historical snapshots (no look-ahead bias)."
                        : "Fewer than 3 return periods; Sharpe/Sortino/volatility require longer history.",
                curve
        );
    }
}
