package com.yubiquant.offline;

import com.yubiquant.datagen.DatasetWriter;
import com.yubiquant.datagen.OrderBookGenerator;
import com.yubiquant.datagen.SyntheticBondGenerator;
import com.yubiquant.engine.calendar.FileBackedCalendar;
import com.yubiquant.engine.calendar.HolidayCalendar;
import com.yubiquant.engine.calendar.WeekendOnlyCalendar;
import com.yubiquant.engine.curve.CurveSnapshot;
import com.yubiquant.engine.daycount.DayCountConvention;
import com.yubiquant.engine.daycount.ReferencePeriod;
import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.pricing.Compounding;
import com.yubiquant.engine.pricing.PriceFromYield;
import com.yubiquant.engine.pricing.PricingContext;
import com.yubiquant.engine.validation.InvariantChecks;
import com.yubiquant.engine.validation.ValidationResult;
import com.yubiquant.engine.validation.ValuationCase;
import com.yubiquant.parity.ParityRunner;

import java.math.BigDecimal;
import java.math.MathContext;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.List;
import java.util.function.Function;

/**
 * Dependency-free engine verification: golden day counts, every engine invariant, the BigDecimal error-bound
 * check and QuantLib parity. Runs with plain javac/java (see `make offline-check`), so the engine can be verified
 * on a machine without Maven Central access. The JUnit/jqwik suites assert the same properties under Maven.
 * Usage: java -cp <classes> com.yubiquant.offline.OfflineEngineCheck [repoRoot]
 */
public final class OfflineEngineCheck {
    private static int failures;

    public static void main(String[] args) throws Exception {
        Path root = Path.of(args.length > 0 ? args[0] : ".");
        golden();
        HolidayCalendar nse = FileBackedCalendar.parse("NSE", Files.readAllLines(root.resolve("src/main/resources/calendars/NSE.txt")));
        Function<String, HolidayCalendar> cals = id -> "NSE".equals(id) ? nse : WeekendOnlyCalendar.INSTANCE;
        InvariantChecks checks = new InvariantChecks(cals);
        List<ValuationCase> cases = new SyntheticBondGenerator(SyntheticBondGenerator.DEFAULT_SEED).generate(2000);
        CurveSnapshot curve = CurveSnapshot.create(DatasetWriter.sampleCurves().get(0).asOf(), "s",
                DatasetWriter.sampleCurves().get(0).points(), Compounding.CONTINUOUS);
        List<InvariantChecks.DemandSample> demand = new OrderBookGenerator(7, 0.02).generate(30);
        int valid = 0;
        for (ValuationCase c : cases) {
            try {
                checks.context(c);
                valid++;
            } catch (EngineException e) {
                System.out.println("  generated case rejected: " + c.terms().bondId() + " " + e.code() + " " + e.getMessage());
            }
        }
        System.out.println("generated 2000 cases, " + valid + " valid");
        for (ValidationResult r : checks.runEngineSuite(cases, curve, demand, nse, 42)) {
            report(r.invariant() + " (" + r.checked() + " checked) " + r.detail(), r.passed());
        }
        errorBound(checks, cases);
        parity(root, checks);
        System.out.println(failures == 0 ? "OFFLINE CHECK: PASS" : "OFFLINE CHECK: FAIL (" + failures + ")");
        System.exit(failures == 0 ? 0 : 1);
    }

    private static void golden() {
        var us = DayCountConvention.THIRTY_360_US.impl();
        var eu = DayCountConvention.THIRTY_E_360.impl();
        LocalDate jan31 = LocalDate.of(2024, 1, 31);
        LocalDate jul31 = LocalDate.of(2024, 7, 31);
        eq("a) 30/360 US 2024-01-31..07-31", us.yearFraction(jan31, jul31), 0.5);
        eq("b) 30E/360 2024-01-31..07-31", eu.yearFraction(jan31, jul31), 0.5);
        eq("b) 30/360 US 2024-02-28..03-31", us.yearFraction(LocalDate.of(2024, 2, 28), LocalDate.of(2024, 3, 31)), 33.0 / 360);
        eq("b) 30E/360 2024-02-28..03-31", eu.yearFraction(LocalDate.of(2024, 2, 28), LocalDate.of(2024, 3, 31)), 32.0 / 360);
        LocalDate j1 = LocalDate.of(2024, 1, 1);
        LocalDate jl1 = LocalDate.of(2024, 7, 1);
        eq("c) ACT/360", DayCountConvention.ACT_360.impl().yearFraction(j1, jl1), 182.0 / 360);
        eq("d) ACT/365F", DayCountConvention.ACT_365F.impl().yearFraction(j1, jl1), 182.0 / 365);
        eq("e) ACT/ACT ISDA", DayCountConvention.ACT_ACT_ISDA.impl().yearFraction(LocalDate.of(2023, 7, 1), jl1), 184.0 / 365 + 182.0 / 366);
        ReferencePeriod ref = new ReferencePeriod(LocalDate.of(2024, 1, 15), LocalDate.of(2024, 7, 15));
        eq("f) ACT/ACT ICMA", DayCountConvention.ACT_ACT_ICMA.impl().yearFraction(LocalDate.of(2024, 1, 15), LocalDate.of(2024, 4, 15), ref, 2), 0.25);
        try {
            DayCountConvention.ACT_ACT_ICMA.impl().yearFraction(j1, jl1);
            report("ICMA without reference period throws", false);
        } catch (EngineException e) {
            report("ICMA without reference period throws " + e.code(), true);
        }
    }

    /** |double dirty - BigDecimal recomputation| < 1e-9 per 100 face on 100 bonds. */
    private static void errorBound(InvariantChecks checks, List<ValuationCase> cases) {
        MathContext mc = MathContext.DECIMAL128;
        double worst = 0;
        int n = 0;
        for (ValuationCase c : cases) {
            if (n == 100) break;
            PricingContext ctx;
            try {
                ctx = checks.context(c);
            } catch (EngineException e) {
                continue;
            }
            n++;
            int f = c.terms().frequency();
            BigDecimal base = BigDecimal.ONE.add(new BigDecimal(c.yield()).divide(BigDecimal.valueOf(f), mc), mc);
            double baseD = 1.0 + c.yield() / f;
            BigDecimal sum = BigDecimal.ZERO;
            for (int i = 0; i < ctx.size(); i++) {
                double e = f * ctx.time(i);
                int k = (int) Math.floor(e);
                double w = e - k;
                BigDecimal df = BigDecimal.ONE.divide(base.pow(k, mc), mc).multiply(new BigDecimal(Math.pow(baseD, -w)), mc);
                sum = sum.add(new BigDecimal(ctx.amount(i)).multiply(df, mc), mc);
            }
            double d = Math.abs(PriceFromYield.dirty(ctx, c.yield(), Compounding.PERIODIC) - sum.doubleValue());
            worst = Math.max(worst, d);
        }
        report("error bound: max |double - BigDecimal| = " + worst + " over " + n + " bonds (< 1e-9)", worst < 1e-9);
    }

    private static void parity(Path root, InvariantChecks checks) throws Exception {
        Path csv = root.resolve("tests/parity/quantlib_reference.csv");
        if (!Files.exists(csv)) {
            report("parity: reference CSV missing", false);
            return;
        }
        ParityRunner.Result r = ParityRunner.run(csv, root.resolve("tests/parity/parity_bonds.json"), checks);
        System.out.println(r.summary());
        report("parity " + r.passed() + "/" + r.total() + " within tolerance, " + r.knownDifferences() + " known differences", r.unexpected() == 0);
    }

    private static void eq(String name, double actual, double expected) {
        report(name + " = " + actual + " (expected " + expected + ")", actual == expected);
    }

    private static void report(String what, boolean ok) {
        if (!ok) failures++;
        System.out.println((ok ? "  PASS " : "  FAIL ") + what);
    }
}
