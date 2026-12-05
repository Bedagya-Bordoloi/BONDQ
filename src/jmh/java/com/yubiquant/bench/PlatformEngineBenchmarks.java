package com.yubiquant.bench;

import com.yubiquant.engine.calendar.WeekendOnlyCalendar;
import com.yubiquant.engine.credit.CreditRating;
import com.yubiquant.engine.credit.CreditRiskCalculator;
import com.yubiquant.engine.credit.CreditSpreadCurve;
import com.yubiquant.engine.curve.CurvePoint;
import com.yubiquant.engine.curve.CurveSnapshot;
import com.yubiquant.engine.curve.DiscountCurve;
import com.yubiquant.engine.curve.InterpolationMethod;
import com.yubiquant.engine.daycount.DayCountConvention;
import com.yubiquant.engine.demand.ClearingPriceSolver;
import com.yubiquant.engine.demand.DemandRow;
import com.yubiquant.engine.demand.ElasticityEstimator;
import com.yubiquant.engine.demand.ElasticityFit;
import com.yubiquant.engine.instrument.Bond;
import com.yubiquant.engine.instrument.BondTerms;
import com.yubiquant.engine.instrument.InstrumentMaster;
import com.yubiquant.engine.lifecycle.DatedCashFlow;
import com.yubiquant.engine.lifecycle.LifecycleRequest;
import com.yubiquant.engine.lifecycle.LifecycleSimulator;
import com.yubiquant.engine.lifecycle.ReinvestmentAssumption;
import com.yubiquant.engine.lifecycle.TaxProfile;
import com.yubiquant.engine.lifecycle.TransactionCosts;
import com.yubiquant.engine.lifecycle.XirrSolver;
import com.yubiquant.engine.marketdata.DataQualityStatus;
import com.yubiquant.engine.portfolio.OptimizationRequest;
import com.yubiquant.engine.portfolio.PortfolioAnalyticsEngine;
import com.yubiquant.engine.portfolio.PortfolioHolding;
import com.yubiquant.engine.portfolio.PortfolioOptimizer;
import com.yubiquant.engine.pricing.Compounding;
import com.yubiquant.engine.pricing.PricingContext;
import com.yubiquant.engine.risk.KeyRateDurationCalculator;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;
import org.openjdk.jmh.infra.Blackhole;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * JMH benchmarks for BONDQ platform subsystems: curve interpolation, KRD,
 * lifecycle simulation, XIRR, credit risk, portfolio aggregation (1,000 holdings),
 * and constrained portfolio optimization.
 */
@State(Scope.Benchmark)
@BenchmarkMode(Mode.AverageTime)
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 5, time = 2)
@Measurement(iterations = 5, time = 2)
@Fork(3)
public class PlatformEngineBenchmarks {

    private LocalDate asOf;
    private InstrumentMaster sampleInst;
    private PricingContext sampleCtx;
    private CurveSnapshot curveSnapshot;
    private DiscountCurve discountCurve;
    private CreditSpreadCurve spreadCurve;
    private LifecycleRequest lifecycleReq;
    private List<DatedCashFlow> xirrFlows;
    private List<PortfolioHolding> holdings1k;
    private OptimizationRequest optRequest;

    @Setup(Level.Trial)
    public void setUp() {
        asOf = LocalDate.of(2026, 6, 15);
        BondTerms terms = BondTerms.fixed("JMH-BOND", 0.075, 2,
                LocalDate.of(2024, 6, 15), LocalDate.of(2034, 6, 15), DayCountConvention.ACT_365F);
        sampleInst = new InstrumentMaster(
                "JMH-BOND", "INE001", "7.50% JMH 2034", "ISS-1", "Issuer 1",
                InstrumentMaster.IssuerType.CORPORATE, "POWER", "INR", BigDecimal.valueOf(100),
                InstrumentMaster.TaxClassification.TAXABLE, "AA+",
                InstrumentMaster.Seniority.SENIOR_SECURED, InstrumentMaster.ListingStatus.LISTED,
                BigDecimal.valueOf(100000), BigDecimal.valueOf(100000),
                InstrumentMaster.LiquidityTier.HIGH, terms, List.of(), List.of(), List.of());

        sampleCtx = PricingContext.build(terms,
                com.yubiquant.engine.cashflow.CashFlowGenerator.generate(Bond.of(terms), WeekendOnlyCalendar.INSTANCE),
                asOf);

        curveSnapshot = CurveSnapshot.create(asOf, "JMH",
                List.of(new CurvePoint(90, 0.064), new CurvePoint(365, 0.066),
                        new CurvePoint(1095, 0.068), new CurvePoint(1825, 0.070),
                        new CurvePoint(3650, 0.073)),
                Compounding.CONTINUOUS);
        discountCurve = new DiscountCurve(curveSnapshot, InterpolationMethod.LINEAR_ZERO, true);
        spreadCurve = CreditSpreadCurve.flat("JMH-SP", "ISS-1", "POWER", CreditRating.AA_PLUS,
                95.0, "JMH", DataQualityStatus.FALLBACK);

        lifecycleReq = new LifecycleRequest(
                sampleInst, LocalDate.of(2025, 6, 15), BigDecimal.valueOf(500_000),
                0.075, null, LocalDate.of(2029, 6, 15),
                LifecycleRequest.ExitMode.EARLY_SALE_BY_YIELD, 0.068, null, null, null,
                Compounding.PERIODIC, TransactionCosts.standardIndianInstitutional(),
                TransactionCosts.standardIndianInstitutional(),
                ReinvestmentAssumption.atRate(0.065), TaxProfile.defaultIndianResident30Pct());

        xirrFlows = List.of(
                new DatedCashFlow(LocalDate.of(2025, 1, 1), new BigDecimal("-100000")),
                new DatedCashFlow(LocalDate.of(2025, 7, 1), new BigDecimal("3750")),
                new DatedCashFlow(LocalDate.of(2026, 1, 1), new BigDecimal("3750")),
                new DatedCashFlow(LocalDate.of(2026, 7, 1), new BigDecimal("3750")),
                new DatedCashFlow(LocalDate.of(2027, 1, 1), new BigDecimal("105500"))
        );

        holdings1k = new ArrayList<>(1000);
        List<OptimizationRequest.CandidateBond> candidates = new ArrayList<>(10);
        for (int i = 0; i < 1000; i++) {
            int tenor = 3 + (i % 12);
            BondTerms bt = BondTerms.fixed("B-" + i, 0.07 + (i % 10) * 0.001, 2,
                    LocalDate.of(2024, 1, 15), LocalDate.of(2024 + tenor, 1, 15), DayCountConvention.ACT_365F);
            InstrumentMaster im = new InstrumentMaster("B-" + i, "ISIN-" + i, "Bond " + i,
                    "ISS-" + (i % 10), "Issuer " + (i % 10), InstrumentMaster.IssuerType.CORPORATE,
                    "POWER", "INR", BigDecimal.valueOf(100), InstrumentMaster.TaxClassification.TAXABLE,
                    "AA+", InstrumentMaster.Seniority.SENIOR_SECURED, InstrumentMaster.ListingStatus.LISTED,
                    BigDecimal.valueOf(100000), BigDecimal.valueOf(100000),
                    InstrumentMaster.LiquidityTier.HIGH, bt, List.of(), List.of(), List.of());
            holdings1k.add(new PortfolioHolding(im, BigDecimal.valueOf(100000), 0.075, 80.0, DataQualityStatus.FALLBACK));
            if (i < 10) {
                candidates.add(new OptimizationRequest.CandidateBond(im, 0.075 + i * 0.001, 80.0, DataQualityStatus.FALLBACK));
            }
        }
        optRequest = new OptimizationRequest(asOf, OptimizationRequest.Strategy.LADDER,
                BigDecimal.valueOf(2_000_000), 1.0, 10.0, Double.MAX_VALUE, 15.0,
                CreditRating.AA, 40.0, 100.0, InstrumentMaster.LiquidityTier.MEDIUM, "INR",
                List.of(), 2000L, candidates);
    }

    @Benchmark
    public void curveConstructionAndDiscountFactor(Blackhole bh) {
        DiscountCurve c = new DiscountCurve(curveSnapshot, InterpolationMethod.LINEAR_ZERO, true);
        bh.consume(c.discountFactor(asOf.plusYears(4)));
    }

    @Benchmark
    public void keyRateDurations(Blackhole bh) {
        bh.consume(KeyRateDurationCalculator.keyRateDurations(sampleCtx, discountCurve, InterpolationMethod.LINEAR_ZERO, true));
    }

    @Benchmark
    public void lifecycleSimulation(Blackhole bh) {
        bh.consume(LifecycleSimulator.simulate(lifecycleReq, WeekendOnlyCalendar.INSTANCE));
    }

    @Benchmark
    public void xirrSolve(Blackhole bh) {
        bh.consume(XirrSolver.solve(xirrFlows));
    }

    @Benchmark
    public void creditRiskAnalysis(Blackhole bh) {
        bh.consume(CreditRiskCalculator.analyze(sampleInst, asOf, 0.068, spreadCurve, 0.45,
                BigDecimal.valueOf(1_000_000), WeekendOnlyCalendar.INSTANCE));
    }

    @Benchmark
    public void portfolioOptimization(Blackhole bh) {
        bh.consume(PortfolioOptimizer.optimize(optRequest, WeekendOnlyCalendar.INSTANCE));
    }

    @Benchmark
    public void portfolioAggregation1k(Blackhole bh) {
        bh.consume(PortfolioAnalyticsEngine.analyze(holdings1k, asOf, WeekendOnlyCalendar.INSTANCE));
    }

    private static final List<DemandRow> DEMAND_ROWS = List.of(
            new DemandRow(95.0, 10000.0 * Math.pow(95.0 / 100.0, -1.8)),
            new DemandRow(98.0, 10000.0 * Math.pow(98.0 / 100.0, -1.8)),
            new DemandRow(100.0, 10000.0),
            new DemandRow(103.0, 10000.0 * Math.pow(103.0 / 100.0, -1.8)),
            new DemandRow(106.0, 10000.0 * Math.pow(106.0 / 100.0, -1.8))
    );
    private static final ElasticityFit DEMAND_FIT = ElasticityFit.scenario(100.0, 10000.0, 1.8);

    @Benchmark
    public void elasticityEstimation(Blackhole bh) {
        bh.consume(ElasticityEstimator.fit(DEMAND_ROWS, 0.6));
    }

    @Benchmark
    public void clearingPriceSolving(Blackhole bh) {
        bh.consume(ClearingPriceSolver.solveEquilibrium(DEMAND_FIT, p -> 5000.0 + 50.0 * p, 50.0, 200.0));
    }
}
