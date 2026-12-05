package com.yubiquant.bench;

import com.yubiquant.application.CalendarRegistry;
import com.yubiquant.application.ScheduleCache;
import com.yubiquant.datagen.SyntheticBondGenerator;
import com.yubiquant.engine.cashflow.CashFlowGenerator;
import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.instrument.Bond;
import com.yubiquant.engine.pricing.Compounding;
import com.yubiquant.engine.pricing.PriceFromYield;
import com.yubiquant.engine.pricing.PricingContext;
import com.yubiquant.engine.pricing.YieldSolver;
import com.yubiquant.engine.risk.RiskCalculator;
import com.yubiquant.engine.validation.ValuationCase;
import org.openjdk.jmh.annotations.Benchmark;
import org.openjdk.jmh.annotations.BenchmarkMode;
import org.openjdk.jmh.annotations.Fork;
import org.openjdk.jmh.annotations.Level;
import org.openjdk.jmh.annotations.Measurement;
import org.openjdk.jmh.annotations.Mode;
import org.openjdk.jmh.annotations.OutputTimeUnit;
import org.openjdk.jmh.annotations.Param;
import org.openjdk.jmh.annotations.Scope;
import org.openjdk.jmh.annotations.Setup;
import org.openjdk.jmh.annotations.State;
import org.openjdk.jmh.annotations.Warmup;
import org.openjdk.jmh.infra.Blackhole;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Per-operation latency of the engine hot paths over 1,000 generated bonds (seed 20261206).
 * The measured optimisation is the schedule cache: compare {@code scheduleAndPrice} with cache=true vs false.
 * Run: make benchmark (writes benchmarks/results/jmh.json).
 */
@State(Scope.Benchmark)
@BenchmarkMode({Mode.AverageTime, Mode.SampleTime})
@OutputTimeUnit(TimeUnit.MICROSECONDS)
@Warmup(iterations = 3, time = 2)
@Measurement(iterations = 5, time = 2)
@Fork(1)
public class EngineBenchmarks {
    @Param({"true", "false"})
    public boolean cache;

    private CalendarRegistry calendars;
    private ScheduleCache schedules;
    private final List<ValuationCase> cases = new ArrayList<>();
    private final List<PricingContext> contexts = new ArrayList<>();
    private final List<BigDecimal> prices = new ArrayList<>();
    private int i;

    @Setup(Level.Trial)
    public void setUp() {
        calendars = new CalendarRegistry();
        schedules = new ScheduleCache(calendars, 10_000);
        schedules.setEnabled(cache);
        for (ValuationCase c : new SyntheticBondGenerator(SyntheticBondGenerator.DEFAULT_SEED).generate(1_200)) {
            try {
                Bond b = Bond.of(c.terms());
                PricingContext ctx = PricingContext.build(c.terms(), CashFlowGenerator.generate(b, calendars.get(c.terms().calendar())), c.settlement());
                cases.add(c);
                contexts.add(ctx);
                prices.add(new BigDecimal(PriceFromYield.dirty(ctx, c.yield(), Compounding.PERIODIC)));
            } catch (EngineException e) {
                // skip invalid generated terms
            }
            if (cases.size() == 1_000) break;
        }
    }

    private int next() {
        i = (i + 1) % cases.size();
        return i;
    }

    @Benchmark
    public void schedule(Blackhole bh) {
        ValuationCase c = cases.get(next());
        bh.consume(CashFlowGenerator.generate(Bond.of(c.terms()), calendars.get(c.terms().calendar())));
    }

    @Benchmark
    public void scheduleAndPrice(Blackhole bh) {
        ValuationCase c = cases.get(next());
        PricingContext ctx = PricingContext.build(c.terms(), schedules.flows(Bond.of(c.terms())), c.settlement());
        bh.consume(PriceFromYield.price(ctx, c.yield(), Compounding.PERIODIC, null));
    }

    @Benchmark
    public void priceOnly(Blackhole bh) {
        int k = next();
        bh.consume(PriceFromYield.dirty(contexts.get(k), cases.get(k).yield(), Compounding.PERIODIC));
    }

    @Benchmark
    public void yieldSolve(Blackhole bh) {
        int k = next();
        bh.consume(YieldSolver.solve(contexts.get(k), prices.get(k), YieldSolver.PriceType.DIRTY, Compounding.PERIODIC, null));
    }

    @Benchmark
    public void risk(Blackhole bh) {
        int k = next();
        bh.consume(RiskCalculator.compute(contexts.get(k), cases.get(k).yield(), Compounding.PERIODIC, null, null));
    }
}
