package com.yubiquant.engine.validation;

import com.yubiquant.engine.calendar.BusinessDayConvention;
import com.yubiquant.engine.calendar.HolidayCalendar;
import com.yubiquant.engine.cashflow.CashFlow;
import com.yubiquant.engine.cashflow.CashFlowGenerator;
import com.yubiquant.engine.cashflow.StubRule;
import com.yubiquant.engine.curve.CurvePoint;
import com.yubiquant.engine.curve.CurveSnapshot;
import com.yubiquant.engine.curve.CurveStatus;
import com.yubiquant.engine.curve.DiscountCurve;
import com.yubiquant.engine.curve.InterpolationMethod;
import com.yubiquant.engine.daycount.DayCountConvention;
import com.yubiquant.engine.demand.ClearingPriceSolver;
import com.yubiquant.engine.demand.DemandRow;
import com.yubiquant.engine.demand.ElasticityEstimator;
import com.yubiquant.engine.demand.ElasticityFit;
import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.error.ErrorCode;
import com.yubiquant.engine.instrument.Bond;
import com.yubiquant.engine.instrument.BondTerms;
import com.yubiquant.engine.instrument.BondType;
import com.yubiquant.engine.pricing.Compounding;
import com.yubiquant.engine.pricing.CurvePricer;
import com.yubiquant.engine.pricing.PriceFromYield;
import com.yubiquant.engine.pricing.PriceResult;
import com.yubiquant.engine.pricing.PricingContext;
import com.yubiquant.engine.pricing.YieldSolver;
import com.yubiquant.engine.risk.RiskBundle;
import com.yubiquant.engine.risk.RiskCalculator;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;
import java.util.function.Function;

/**
 * Executable versions of the engine-level invariants (I1-I13, I16-I19). Used by the JUnit/jqwik suites and
 * by the evaluation runner, so the same code that is unit-tested is what prints "Invariants: n/20 pass".
 * Each check returns a {@link ValidationResult} naming the first counter-example instead of throwing.
 * I14, I15 and I20 need the batch executor and audit store and live in the application layer.
 */
public final class InvariantChecks {
    private final Function<String, HolidayCalendar> calendars;

    public InvariantChecks(Function<String, HolidayCalendar> calendars) {
        this.calendars = calendars;
    }

    public PricingContext context(ValuationCase c) {
        Bond b = Bond.of(c.terms());
        List<CashFlow> flows = CashFlowGenerator.generate(b, calendars.apply(c.terms().calendar()));
        return PricingContext.build(c.terms(), flows, c.settlement());
    }

    private interface CaseCheck {
        String check(ValuationCase c, PricingContext ctx);
    }

    private ValidationResult forAll(String name, List<ValuationCase> cases, CaseCheck check) {
        int n = 0;
        for (ValuationCase c : cases) {
            PricingContext ctx;
            try {
                ctx = context(c);
            } catch (EngineException e) {
                continue; // invalid generated terms are covered by I10, not by numeric invariants
            }
            n++;
            String failure;
            try {
                failure = check.check(c, ctx);
            } catch (RuntimeException e) {
                failure = "threw " + e;
            }
            if (failure != null) {
                return ValidationResult.fail(name, n, c.terms().bondId() + ": " + failure);
            }
        }
        return ValidationResult.pass(name, n);
    }

    public ValidationResult i1DirtyEqualsCleanPlusAccrued(List<ValuationCase> cases) {
        return forAll("I1", cases, (c, ctx) -> {
            PriceResult p = PriceFromYield.price(ctx, c.yield(), Compounding.PERIODIC, null);
            return p.dirty().compareTo(p.clean().add(p.accrued())) == 0 ? null : "dirty != clean + accrued";
        });
    }

    public ValidationResult i2PriceDecreasingInYield(List<ValuationCase> cases) {
        return forAll("I2", cases, (c, ctx) -> {
            double prev = Double.POSITIVE_INFINITY;
            for (double y = c.yield() - 0.02; y <= c.yield() + 0.02 + 1e-12; y += 0.0025) {
                double p = PriceFromYield.dirty(ctx, y, Compounding.PERIODIC);
                if (!(p < prev)) return "P(" + y + ")=" + p + " not below " + prev;
                prev = p;
            }
            return null;
        });
    }

    public ValidationResult i3ConvexityPositive(List<ValuationCase> cases) {
        return forAll("I3", cases, (c, ctx) -> {
            if (c.terms().type() != BondType.FIXED) return null;
            double cx = RiskCalculator.compute(ctx, c.yield(), Compounding.PERIODIC, null, null).convexity();
            return cx > 0 ? null : "convexity " + cx;
        });
    }

    public ValidationResult i4YieldRoundTrip(List<ValuationCase> cases) {
        return forAll("I4", cases, (c, ctx) -> {
            double p = PriceFromYield.dirty(ctx, c.yield(), Compounding.PERIODIC);
            double y = YieldSolver.solve(ctx, new BigDecimal(p), YieldSolver.PriceType.DIRTY, Compounding.PERIODIC, null).yield();
            return Math.abs(y - c.yield()) <= 1e-9 ? null : "round trip " + c.yield() + " -> " + y;
        });
    }

    /** I5: a bond with coupon == yield settling on a coupon date prices at exactly 100.00000000. */
    public ValidationResult i5ParBond(int samples, long seed) {
        SplittableRandom r = new SplittableRandom(seed);
        int[] freqs = {1, 2, 4, 12};
        DayCountConvention[] dcs = {DayCountConvention.ACT_ACT_ICMA, DayCountConvention.THIRTY_360_US, DayCountConvention.THIRTY_E_360};
        for (int i = 0; i < samples; i++) {
            int f = freqs[r.nextInt(freqs.length)];
            int m = 12 / f;
            DayCountConvention dc = dcs[r.nextInt(dcs.length)];
            LocalDate issue = LocalDate.of(2016 + r.nextInt(8), 1 + r.nextInt(12), 1 + r.nextInt(28));
            int periods = 2 + r.nextInt(40 * f / (f == 12 ? 4 : 1));
            LocalDate maturity = issue.plusMonths((long) m * periods);
            double c = (1 + r.nextInt(96)) / 800.0;
            BondTerms t = BondTerms.fixed("par-" + i, c, f, issue, maturity, dc);
            LocalDate settle = issue.plusMonths((long) m * r.nextInt(periods));
            PricingContext ctx = context(new ValuationCase(t, settle, c));
            PriceResult p = PriceFromYield.price(ctx, c, Compounding.PERIODIC, null);
            if (p.clean().compareTo(new BigDecimal("100.00000000")) != 0) {
                return ValidationResult.fail("I5", i + 1, t.bondId() + " " + dc + " f=" + f + " clean=" + p.clean());
            }
        }
        return ValidationResult.pass("I5", samples);
    }

    public ValidationResult i6ZeroDuration(List<ValuationCase> cases) {
        return forAll("I6", cases, (c, ctx) -> {
            if (c.terms().type() != BondType.ZERO) return null;
            RiskBundle rb = RiskCalculator.compute(ctx, c.yield(), Compounding.PERIODIC, null, null);
            return Math.abs(rb.macaulayDuration() - ctx.maturityTime()) <= 1e-9 ? null
                    : "macaulay " + rb.macaulayDuration() + " vs T " + ctx.maturityTime();
        });
    }

    public ValidationResult i7Dv01MatchesFiniteDifference(List<ValuationCase> cases) {
        return forAll("I7", cases, (c, ctx) -> {
            RiskBundle rb = RiskCalculator.compute(ctx, c.yield(), Compounding.PERIODIC, null, null);
            double diff = Math.abs(rb.dv01() - rb.dv01FiniteDifference());
            return diff <= RiskCalculator.DV01_FD_TOLERANCE ? null : "dv01 " + rb.dv01() + " fd " + rb.dv01FiniteDifference();
        });
    }

    public ValidationResult i8ScheduleWellFormed(List<ValuationCase> cases) {
        return forAll("I8", cases, (c, ctx) -> {
            List<CashFlow> flows = CashFlowGenerator.generate(Bond.of(c.terms()), calendars.apply(c.terms().calendar()));
            Invariants.checkSchedule(flows); // throws on violation
            return null;
        });
    }

    public ValidationResult i9NoFlowOnOrBeforeSettlement(List<ValuationCase> cases) {
        return forAll("I9", cases, (c, ctx) -> {
            for (int i = 0; i < ctx.size(); i++) {
                if (!ctx.payDate(i).isAfter(c.settlement())) return "flow " + ctx.payDate(i) + " included";
            }
            // settling exactly on a payment date must exclude that payment
            List<CashFlow> flows = CashFlowGenerator.generate(Bond.of(c.terms()), calendars.apply(c.terms().calendar()));
            if (flows.size() > 1) {
                LocalDate onCoupon = flows.get(0).paymentDate();
                PricingContext on = PricingContext.build(c.terms(), flows, onCoupon);
                if (!on.payDate(0).isAfter(onCoupon)) return "flow on settlement date was discounted";
            }
            return null;
        });
    }

    /** I10: every invalid input raises a typed EngineException; NaN/Infinity never escape. */
    public ValidationResult i10TypedErrors(List<ValuationCase> cases) {
        int n = 0;
        for (ValuationCase c : cases) {
            BondTerms t = c.terms();
            List<BondTerms> bad = List.of(
                    new BondTerms(t.bondId(), t.type(), t.faceValue(), t.couponRate(), 0, t.issueDate(), t.maturityDate(), t.dayCount(), t.businessDayConvention(), t.calendar(), t.eomRule(), t.adjustAccrual(), null, null, 0, 0, t.lastResetRate()),
                    new BondTerms(t.bondId(), BondType.FIXED, t.faceValue(), -0.01, t.frequency(), t.issueDate(), t.maturityDate(), t.dayCount(), t.businessDayConvention(), t.calendar(), t.eomRule(), t.adjustAccrual(), null, null, 0, 0, null),
                    new BondTerms(t.bondId(), t.type(), BigDecimal.ZERO, t.couponRate(), t.frequency(), t.issueDate(), t.maturityDate(), t.dayCount(), t.businessDayConvention(), t.calendar(), t.eomRule(), t.adjustAccrual(), null, null, 0, 0, t.lastResetRate()),
                    new BondTerms(t.bondId(), t.type(), t.faceValue(), t.couponRate(), t.frequency(), t.maturityDate(), t.issueDate(), t.dayCount(), t.businessDayConvention(), t.calendar(), t.eomRule(), t.adjustAccrual(), null, null, 0, 0, t.lastResetRate()));
            for (BondTerms b : bad) {
                n++;
                try {
                    Bond.of(b);
                    return ValidationResult.fail("I10", n, t.bondId() + ": invalid terms accepted");
                } catch (EngineException expected) {
                    // typed: ok
                } catch (RuntimeException other) {
                    return ValidationResult.fail("I10", n, t.bondId() + ": untyped " + other);
                }
            }
            try {
                PricingContext ctx = context(c);
                n++;
                try {
                    PriceFromYield.price(ctx, Double.NaN, Compounding.PERIODIC, null);
                    return ValidationResult.fail("I10", n, "NaN yield accepted");
                } catch (EngineException expected) {
                    // ok
                }
                for (String badPrice : new String[]{"0", "-1"}) {
                    try {
                        YieldSolver.solve(ctx, new BigDecimal(badPrice), YieldSolver.PriceType.CLEAN, Compounding.PERIODIC, null);
                        return ValidationResult.fail("I10", n, "non-positive price " + badPrice + " solved");
                    } catch (EngineException expected) {
                        if (expected.code() != ErrorCode.NO_YIELD_SOLUTION) return ValidationResult.fail("I10", n, "wrong code " + expected.code());
                    }
                }
            } catch (EngineException skip) {
                // generated case itself invalid: already a typed error
            }
        }
        return ValidationResult.pass("I10", n);
    }

    public static ValidationResult i11CurveShape(CurveSnapshot sample) {
        try {
            CurveSnapshot.create(LocalDate.of(2026, 1, 1), "dup", List.of(new CurvePoint(30, 0.05), new CurvePoint(30, 0.051)), Compounding.CONTINUOUS);
            return ValidationResult.fail("I11", 1, "duplicate tenors accepted");
        } catch (EngineException expected) {
            // ok
        }
        try {
            CurveSnapshot.create(LocalDate.of(2026, 1, 1), "unsorted", List.of(new CurvePoint(60, 0.05), new CurvePoint(30, 0.051)), Compounding.CONTINUOUS);
            return ValidationResult.fail("I11", 2, "unsorted tenors accepted");
        } catch (EngineException expected) {
            // ok
        }
        boolean nonNeg = sample.points().stream().allMatch(p -> p.zeroRate() >= 0);
        if (nonNeg && sample.status() == CurveStatus.ACTIVE) {
            DiscountCurve dc = new DiscountCurve(sample, InterpolationMethod.LINEAR_ZERO, false);
            double prev = 1.0;
            CurvePoint last = sample.points().get(sample.points().size() - 1);
            for (int d = sample.points().get(0).tenorDays(); d <= last.tenorDays(); d += 7) {
                double df = dc.discountFactor(sample.asOf().plusDays(d));
                if (df > prev + 1e-15) return ValidationResult.fail("I11", 3, "DF increases at " + d + "d");
                prev = df;
            }
        }
        return ValidationResult.pass("I11", 3);
    }

    public static ValidationResult i12CompoundingConsistency(CurveSnapshot active) {
        DiscountCurve dc = new DiscountCurve(active, InterpolationMethod.LINEAR_ZERO, false);
        for (Compounding c : Compounding.values()) {
            try {
                CurvePricer.checkCompounding(c, dc);
                if (c != Compounding.CONTINUOUS) return ValidationResult.fail("I12", 1, c + " accepted against CONTINUOUS curve");
            } catch (EngineException e) {
                if (c == Compounding.CONTINUOUS) return ValidationResult.fail("I12", 1, "matching compounding rejected");
            }
        }
        try {
            CurveSnapshot.create(active.asOf(), "x", active.points(), Compounding.ANNUAL);
            return ValidationResult.fail("I12", 2, "non-continuous snapshot accepted");
        } catch (EngineException expected) {
            return ValidationResult.pass("I12", 2);
        }
    }

    public static ValidationResult i13RejectedNeverPrices() {
        CurveSnapshot rejected = CurveSnapshot.create(LocalDate.of(2026, 1, 1), "bad",
                List.of(new CurvePoint(365, 0.09), new CurvePoint(730, 0.04)), Compounding.CONTINUOUS);
        if (rejected.status() != CurveStatus.REJECTED) return ValidationResult.fail("I13", 1, "inverted DF curve not rejected");
        try {
            new DiscountCurve(rejected, InterpolationMethod.LINEAR_ZERO, false);
            return ValidationResult.fail("I13", 1, "REJECTED snapshot priced");
        } catch (EngineException e) {
            return e.code() == ErrorCode.STALE_SNAPSHOT ? ValidationResult.pass("I13", 1)
                    : ValidationResult.fail("I13", 1, "wrong code " + e.code());
        }
    }

    /** I16 over pre-generated books: rows plus the true elasticity used to generate them. */
    public record DemandSample(List<DemandRow> rows, double trueElasticity) {}

    public static ValidationResult i16DemandRecovery(List<DemandSample> samples) {
        int n = 0;
        for (DemandSample s : samples) {
            n++;
            ElasticityFit fit;
            try {
                fit = ElasticityEstimator.fit(s.rows(), ElasticityEstimator.DEFAULT_MIN_R_SQUARED);
            } catch (EngineException e) {
                return ValidationResult.fail("I16", n, "fit rejected: " + e.getMessage());
            }
            if (Math.abs(fit.elasticity() - s.trueElasticity()) > 3 * fit.standardError()) {
                return ValidationResult.fail("I16", n, "e=" + fit.elasticity() + " true=" + s.trueElasticity() + " se=" + fit.standardError());
            }
            double supply = fit.quantityAt(100.0) * 0.8;
            ClearingPriceSolver.ClearingResult cr = ClearingPriceSolver.solve(fit, supply, null);
            if (Math.abs(fit.quantityAt(cr.clearingPrice()) - supply) / supply > 1e-6) {
                return ValidationResult.fail("I16", n, "Q(P*) != S");
            }
        }
        return ValidationResult.pass("I16", n);
    }

    public ValidationResult i17IcmaFullPeriod(List<ValuationCase> cases) {
        return forAll("I17", cases, (c, ctx) -> {
            if (c.terms().dayCount() != DayCountConvention.ACT_ACT_ICMA || c.terms().type() == BondType.ZERO) return null;
            for (CashFlow cf : CashFlowGenerator.generate(Bond.of(c.terms()), calendars.apply(c.terms().calendar()))) {
                if (cf.stubRule() == StubRule.REGULAR && cf.yearFraction() != 1.0 / c.terms().frequency()) {
                    return "regular period " + cf.accrualStart() + " yf=" + cf.yearFraction();
                }
                if (cf.stubRule() == StubRule.REGULAR && c.terms().type() == BondType.FIXED) {
                    BigDecimal accrued = BigDecimal.valueOf(100).multiply(BigDecimal.valueOf(cf.rate())).multiply(new BigDecimal(cf.yearFraction()));
                    BigDecimal expected = BigDecimal.valueOf(100).multiply(BigDecimal.valueOf(cf.rate())).multiply(new BigDecimal(1.0 / c.terms().frequency()));
                    if (accrued.compareTo(expected) != 0) return "accrued " + accrued + " != coupon/f " + expected;
                }
            }
            return null;
        });
    }

    public static ValidationResult i18ThirtyUsVsE(int samples, long seed) {
        SplittableRandom r = new SplittableRandom(seed);
        var us = DayCountConvention.THIRTY_360_US.impl();
        var eu = DayCountConvention.THIRTY_E_360.impl();
        int checked = 0;
        for (int i = 0; i < samples; i++) {
            LocalDate a = LocalDate.of(2000 + r.nextInt(40), 1, 1).plusDays(r.nextInt(366));
            LocalDate b = a.plusDays(r.nextInt(4000));
            if (a.getDayOfMonth() == 31 || b.getDayOfMonth() == 31) continue;
            checked++;
            if (us.yearFraction(a, b) != eu.yearFraction(a, b)) {
                return ValidationResult.fail("I18", checked, a + ".." + b + " differ");
            }
        }
        LocalDate d1 = LocalDate.of(2024, 2, 28);
        LocalDate d2 = LocalDate.of(2024, 3, 31);
        if (us.yearFraction(d1, d2) != 33.0 / 360 || eu.yearFraction(d1, d2) != 32.0 / 360) {
            return ValidationResult.fail("I18", checked, "documented case 2024-02-28..2024-03-31 wrong");
        }
        return ValidationResult.pass("I18", checked + 1);
    }

    public static ValidationResult i19BusinessDayDirection(HolidayCalendar cal, int samples, long seed) {
        SplittableRandom r = new SplittableRandom(seed);
        for (int i = 0; i < samples; i++) {
            LocalDate d = LocalDate.of(2024, 1, 1).plusDays(r.nextInt(4 * 366));
            LocalDate f = BusinessDayConvention.FOLLOWING.adjust(d, cal);
            LocalDate p = BusinessDayConvention.PRECEDING.adjust(d, cal);
            LocalDate mf = BusinessDayConvention.MODIFIED_FOLLOWING.adjust(d, cal);
            if (f.isBefore(d) || p.isAfter(d) || mf.getMonth() != d.getMonth() || !cal.isBusinessDay(f)
                    || !cal.isBusinessDay(p) || !cal.isBusinessDay(mf)) {
                return ValidationResult.fail("I19", i + 1, "date " + d + " f=" + f + " p=" + p + " mf=" + mf);
            }
        }
        return ValidationResult.pass("I19", samples);
    }

    /** Runs every engine-level check; the application adds I14, I15, I20. */
    public List<ValidationResult> runEngineSuite(List<ValuationCase> cases, CurveSnapshot sampleCurve,
                                                 List<DemandSample> demand, HolidayCalendar holidayCalendar, long seed) {
        List<ValidationResult> out = new ArrayList<>();
        out.add(i1DirtyEqualsCleanPlusAccrued(cases));
        out.add(i2PriceDecreasingInYield(cases));
        out.add(i3ConvexityPositive(cases));
        out.add(i4YieldRoundTrip(cases));
        out.add(i5ParBond(200, seed));
        out.add(i6ZeroDuration(cases));
        out.add(i7Dv01MatchesFiniteDifference(cases));
        out.add(i8ScheduleWellFormed(cases));
        out.add(i9NoFlowOnOrBeforeSettlement(cases));
        out.add(i10TypedErrors(cases.subList(0, Math.min(50, cases.size()))));
        out.add(i11CurveShape(sampleCurve));
        out.add(i12CompoundingConsistency(sampleCurve));
        out.add(i13RejectedNeverPrices());
        out.add(i16DemandRecovery(demand));
        out.add(i17IcmaFullPeriod(cases));
        out.add(i18ThirtyUsVsE(5000, seed));
        out.add(i19BusinessDayDirection(holidayCalendar, 5000, seed));
        return out;
    }
}
