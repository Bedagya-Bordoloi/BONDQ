package com.yubiquant.application.dashboard;

import com.yubiquant.application.dashboard.DashboardView.CurveQuote;
import com.yubiquant.application.dashboard.DashboardView.EventView;
import com.yubiquant.application.dashboard.DashboardView.HoldingView;
import com.yubiquant.application.dashboard.DashboardView.Kpis;
import com.yubiquant.application.dashboard.DashboardView.RecentValuation;
import com.yubiquant.application.dashboard.DashboardView.SeriesPoint;
import com.yubiquant.application.dashboard.DashboardView.Slice;
import com.yubiquant.engine.EngineInfo;
import com.yubiquant.engine.calendar.BusinessDayConvention;
import com.yubiquant.engine.calendar.HolidayCalendar;
import com.yubiquant.engine.cashflow.CashFlow;
import com.yubiquant.engine.cashflow.CashFlowGenerator;
import com.yubiquant.engine.cashflow.CashFlowType;
import com.yubiquant.engine.curve.CurvePoint;
import com.yubiquant.engine.daycount.DayCountConvention;
import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.instrument.Bond;
import com.yubiquant.engine.instrument.BondTerms;
import com.yubiquant.engine.instrument.BondType;
import com.yubiquant.engine.pricing.Compounding;
import com.yubiquant.engine.pricing.PriceFromYield;
import com.yubiquant.engine.pricing.PricingContext;
import com.yubiquant.engine.risk.RiskBundle;
import com.yubiquant.engine.risk.RiskCalculator;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.function.Function;

/**
 * Builds the dashboard read model by running the real engine over a demo rupee bond book. No Spring, no I/O, so
 * the same code backs both the Spring endpoint and the JDK dev server.
 *
 * <p>Market history is a <b>simulated</b> parallel yield path (seeded random walk ending at today's yields): there is
 * no market-data feed in this project. Every price on the page is a genuine engine valuation at those yields.
 */
public final class DashboardAssembler {
    public static final String CURRENCY = "INR";
    private static final int WEEKS = 52;
    private static final long PATH_SEED = 20261206L;

    /** A position: term sheet, face amount held, and today's market yield. */
    public record Holding(String name, String issuer, BondTerms terms, double notional, double yield) {}

    private final Function<String, HolidayCalendar> calendars;
    private final List<Holding> book;

    public DashboardAssembler(Function<String, HolidayCalendar> calendars) {
        this(calendars, demoBook());
    }

    public DashboardAssembler(Function<String, HolidayCalendar> calendars, List<Holding> book) {
        this.calendars = calendars;
        this.book = List.copyOf(book);
    }

    public List<Holding> book() {
        return book;
    }

    public static List<Holding> demoBook() {
        List<Holding> b = new ArrayList<>();
        b.add(h("GOI-2033", "GOI 7.18% 2033", "Government of India", BondType.FIXED, 0.0718, 2, "2023-07-24", "2033-07-24",
                DayCountConvention.THIRTY_360_US, null, null, 25_000_000, 0.0672));
        b.add(h("GOI-2053", "GOI 7.30% 2053", "Government of India", BondType.FIXED, 0.0730, 2, "2023-06-19", "2053-06-19",
                DayCountConvention.THIRTY_360_US, null, null, 15_000_000, 0.0712));
        b.add(h("HDFCB-2028", "HDFC Bank 7.80% 2028", "HDFC Bank", BondType.FIXED, 0.0780, 1, "2023-05-03", "2028-05-03",
                DayCountConvention.ACT_365F, null, null, 10_000_000, 0.0745));
        b.add(h("NTPC-2034", "NTPC 7.44% 2034", "NTPC Ltd", BondType.FIXED, 0.0744, 1, "2024-08-15", "2034-08-15",
                DayCountConvention.ACT_365F, null, null, 8_000_000, 0.0731));
        b.add(h("GOI-FRB-2034", "GOI FRB 2034", "Government of India", BondType.FLOATING, 0.0, 2, "2021-10-30", "2034-10-30",
                DayCountConvention.ACT_365F, 0.0122, 0.0565, 7_000_000, 0.0705));
        b.add(h("STRIP-2031", "GOI STRIPS Nov-2031", "Government of India", BondType.ZERO, 0.0, 2, "2021-11-15", "2031-11-15",
                DayCountConvention.ACT_365F, null, null, 6_000_000, 0.0688));
        b.add(h("BAJFIN-2029", "Bajaj Finance 8.10% 2029", "Bajaj Finance", BondType.FIXED, 0.0810, 1, "2024-01-10", "2029-01-10",
                DayCountConvention.ACT_365F, null, null, 5_000_000, 0.0790));
        b.add(h("REC-2031", "REC 7.55% 2031", "REC Ltd", BondType.FIXED, 0.0755, 2, "2021-03-26", "2031-03-26",
                DayCountConvention.ACT_ACT_ICMA, null, null, 4_000_000, 0.0735));
        return b;
    }

    private static Holding h(String id, String name, String issuer, BondType type, double coupon, int f, String issue,
                             String maturity, DayCountConvention dc, Double spread, Double reset, double notional, double y) {
        BondTerms t = new BondTerms(id, type, BigDecimal.valueOf(100), coupon, f, LocalDate.parse(issue), LocalDate.parse(maturity),
                dc, BusinessDayConvention.MODIFIED_FOLLOWING, "NSE", false, false, null, null, 0,
                spread == null ? 0.0 : spread, reset);
        return new Holding(name, issuer, t, notional, y);
    }

    private record Valued(Holding h, PricingContext ctx, double dirty, double clean, double accrued, RiskBundle risk) {}

    private Valued value(Holding h, LocalDate asOf, double yieldShift) {
        Bond b = Bond.of(h.terms());
        List<CashFlow> flows = CashFlowGenerator.generate(b, calendars.apply(h.terms().calendar()));
        PricingContext ctx = PricingContext.build(h.terms(), flows, asOf);
        double y = h.yield() + yieldShift;
        double dirty = PriceFromYield.dirty(ctx, y, Compounding.PERIODIC);
        double accrued = ctx.accrued().doubleValue();
        RiskBundle risk = RiskCalculator.compute(ctx, y, Compounding.PERIODIC, BigDecimal.valueOf(h.notional()), null);
        return new Valued(h, ctx, dirty, dirty - accrued, accrued, risk);
    }

    /**
     * Full-reprices the demo portfolio under seven parallel discount-yield shocks.
     * Cash flows are generated once per holding and reused across all scenarios.
     */
    public ScenarioAnalysisView scenarios(LocalDate asOf) {
        int[] shocksBp = {-100, -50, -25, 0, 25, 50, 100};
        List<ScenarioContext> contexts = new ArrayList<>();
        for (Holding h : book) {
            Bond bond = Bond.of(h.terms());
            List<CashFlow> flows = CashFlowGenerator.generate(bond, calendars.apply(h.terms().calendar()));
            PricingContext ctx = PricingContext.build(h.terms(), flows, asOf);
            contexts.add(new ScenarioContext(h, ctx));
        }

        List<ScenarioAnalysisView.HoldingScenario> baseHoldings = scenarioHoldings(contexts, 0.0);
        double baseMarketValue = baseHoldings.stream().mapToDouble(ScenarioAnalysisView.HoldingScenario::marketValue).sum();
        List<ScenarioAnalysisView.Scenario> scenarios = new ArrayList<>();
        for (int shockBp : shocksBp) {
            double shift = shockBp / 10_000.0;
            List<ScenarioAnalysisView.HoldingScenario> rawHoldings = scenarioHoldings(contexts, shift);
            List<ScenarioAnalysisView.HoldingScenario> holdings = new ArrayList<>();
            for (int i = 0; i < rawHoldings.size(); i++) {
                ScenarioAnalysisView.HoldingScenario current = rawHoldings.get(i);
                ScenarioAnalysisView.HoldingScenario base = baseHoldings.get(i);
                double holdingPnl = current.marketValue() - base.marketValue();
                holdings.add(new ScenarioAnalysisView.HoldingScenario(current.bondId(), current.name(), current.baseYield(),
                        current.scenarioYield(), current.cleanPrice(), current.dirtyPrice(), current.accruedInterest(),
                        current.marketValue(), round(holdingPnl, 2), base.marketValue() == 0 ? 0 : round(holdingPnl / base.marketValue() * 100.0, 4),
                        current.modifiedDuration(), current.convexity(), current.dv01()));
            }
            double marketValue = holdings.stream().mapToDouble(ScenarioAnalysisView.HoldingScenario::marketValue).sum();
            double yieldWeighted = 0.0;
            double durationWeighted = 0.0;
            double convexityWeighted = 0.0;
            double dv01 = 0.0;
            for (ScenarioAnalysisView.HoldingScenario h : holdings) {
                yieldWeighted += h.scenarioYield() * h.marketValue();
                durationWeighted += h.modifiedDuration() * h.marketValue();
                convexityWeighted += h.convexity() * h.marketValue();
                dv01 += h.dv01();
            }
            double pnl = marketValue - baseMarketValue;
            scenarios.add(new ScenarioAnalysisView.Scenario(shockBp, shift, round(marketValue, 2), round(pnl, 2),
                    baseMarketValue == 0 ? 0 : round(pnl / baseMarketValue * 100.0, 4),
                    marketValue > 0 ? round(yieldWeighted / marketValue, 8) : 0,
                    marketValue > 0 ? round(durationWeighted / marketValue, 6) : 0,
                    marketValue > 0 ? round(convexityWeighted / marketValue, 6) : 0,
                    round(dv01, 2), holdings));
        }
        return new ScenarioAnalysisView(asOf, CURRENCY,
                "Full repricing under parallel discount-yield shocks; floating-rate cash flows use the current reset and do not forecast future benchmark resets.",
                List.copyOf(scenarios));
    }

    private record ScenarioContext(Holding holding, PricingContext pricingContext) {}

    private List<ScenarioAnalysisView.HoldingScenario> scenarioHoldings(List<ScenarioContext> contexts, double shift) {
        List<ScenarioAnalysisView.HoldingScenario> out = new ArrayList<>();
        for (ScenarioContext context : contexts) {
            Holding h = context.holding();
            PricingContext ctx = context.pricingContext();
            double y = h.yield() + shift;
            double dirty = PriceFromYield.dirty(ctx, y, Compounding.PERIODIC);
            double accruedPer100 = ctx.accrued().doubleValue();
            RiskBundle risk = RiskCalculator.compute(ctx, y, Compounding.PERIODIC, BigDecimal.valueOf(h.notional()), null);
            double scale = h.notional() / 100.0;
            double marketValue = dirty * scale;
            out.add(new ScenarioAnalysisView.HoldingScenario(h.terms().bondId(), h.name(), round(h.yield(), 8), round(y, 8),
                    round(dirty - accruedPer100, 8), round(dirty, 8), round(accruedPer100 * scale, 2),
                    round(marketValue, 2), 0.0, 0.0, round(risk.modifiedDuration(), 6),
                    round(risk.convexity(), 6), round(risk.dv01Notional(), 2)));
        }
        return out;
    }

    /** Parallel shift (decimal) for each weekly date; index WEEKS = asOf with shift 0. */
    static double[] yieldPath() {
        SplittableRandom r = new SplittableRandom(PATH_SEED);
        double[] steps = new double[WEEKS + 1];
        double level = 0.0;
        for (int i = WEEKS; i > 0; i--) { // walk backwards from today so the path ends exactly at 0
            steps[i] = level;
            level += (r.nextDouble() - 0.47) * 0.0009 + 0.00012; // gentle rally into today: yields were higher a year ago
        }
        steps[0] = level;
        return steps;
    }

    public DashboardView assemble(LocalDate asOf, List<RecentValuation> recent) {
        List<String> warnings = new ArrayList<>();
        double[] path = yieldPath();

        // today's book
        List<Valued> today = new ArrayList<>();
        for (Holding h : book) {
            try {
                today.add(value(h, asOf, 0.0));
            } catch (EngineException e) {
                warnings.add(h.terms().bondId() + ": " + e.code() + " " + e.getMessage());
            }
        }
        double mv = 0;
        double accrued = 0;
        double dv01 = 0;
        double yieldW = 0;
        double durW = 0;
        for (Valued v : today) {
            double scale = v.h().notional() / 100.0;
            double m = v.dirty() * scale;
            mv += m;
            accrued += v.accrued() * scale;
            dv01 += v.risk().dv01Notional();
            yieldW += v.h().yield() * m;
            durW += v.risk().modifiedDuration() * m;
        }
        double wYield = mv > 0 ? yieldW / mv : 0;
        double wDur = mv > 0 ? durW / mv : 0;

        // weekly history: dirty value + cash received since the start of the window (total-return style)
        List<SeriesPoint> perf = new ArrayList<>();
        LocalDate start = asOf.minusWeeks(WEEKS);
        double weekAgoMv = mv;
        double weekAgoAccrued = accrued;
        double weekAgoDv01 = dv01;
        double weekAgoYieldW = 0;
        for (int i = 0; i <= WEEKS; i++) {
            LocalDate d = start.plusWeeks(i);
            double total = 0;
            double acc = 0;
            double dv = 0;
            double yw = 0;
            double mvd = 0;
            for (Holding h : book) {
                try {
                    Valued v = i == WEEKS ? find(today, h) : value(h, d, path[i]);
                    if (v == null) continue;
                    double scale = h.notional() / 100.0;
                    total += v.dirty() * scale + cashReceived(h, start, d) * scale;
                    acc += v.accrued() * scale;
                    dv += v.risk().dv01Notional();
                    yw += (h.yield() + path[i]) * v.dirty() * scale;
                    mvd += v.dirty() * scale;
                } catch (EngineException e) {
                    // bond not yet issued / matured on that date: excluded from that point
                }
            }
            perf.add(new SeriesPoint(d, round(total, 2)));
            if (i == WEEKS - 1) {
                weekAgoMv = mvd;
                weekAgoAccrued = acc;
                weekAgoDv01 = dv;
                weekAgoYieldW = mvd > 0 ? yw / mvd : 0;
            }
        }

        Kpis kpis = new Kpis(round(mv, 2), pct(mv, weekAgoMv), round(accrued, 2), pct(accrued, weekAgoAccrued), round(dv01, 2),
                pct(dv01, weekAgoDv01), round(wYield, 6), round((wYield - weekAgoYieldW) * 10_000, 2), round(wDur, 4), today.size());

        // allocation
        Map<String, Double> byType = new LinkedHashMap<>();
        Map<String, Double> byMat = new LinkedHashMap<>();
        for (String k : List.of("0-3Y", "3-7Y", "7-15Y", "15Y+")) byMat.put(k, 0.0);
        for (Valued v : today) {
            double m = v.dirty() * v.h().notional() / 100.0;
            String type = switch (v.h().terms().type()) {
                case FIXED -> v.h().issuer().startsWith("Government") ? "G-Sec Fixed" : "Corporate Fixed";
                case ZERO -> "Zero Coupon";
                case FLOATING -> "Floating Rate";
            };
            byType.merge(type, m, Double::sum);
            double years = ChronoUnit.DAYS.between(asOf, v.h().terms().maturityDate()) / 365.25;
            byMat.merge(years < 3 ? "0-3Y" : years < 7 ? "3-7Y" : years < 15 ? "7-15Y" : "15Y+", m, Double::sum);
        }

        // holdings, largest first
        List<HoldingView> holdings = new ArrayList<>();
        for (Valued v : today) {
            Holding h = v.h();
            double m = v.dirty() * h.notional() / 100.0;
            double coupon = h.terms().type() == BondType.FLOATING
                    ? h.terms().lastResetRate() + h.terms().floatingSpread() : h.terms().couponRate();
            holdings.add(new HoldingView(h.terms().bondId(), h.name(), h.issuer(), h.terms().type().name(), round(coupon, 6),
                    h.terms().maturityDate(), h.notional(), round(h.yield(), 6), round(v.clean(), 6), round(v.dirty(), 6),
                    round(m, 2), mv > 0 ? round(m / mv, 6) : 0, round(v.risk().modifiedDuration(), 4), round(v.risk().dv01Notional(), 2)));
        }
        holdings.sort(Comparator.comparingDouble(HoldingView::marketValue).reversed());

        // next cash flows across the book
        List<EventView> events = new ArrayList<>();
        for (Valued v : today) {
            Holding h = v.h();
            for (CashFlow cf : CashFlowGenerator.generate(Bond.of(h.terms()), calendars.apply(h.terms().calendar()))) {
                if (!cf.paymentDate().isAfter(asOf)) continue;
                String kind = cf.type() == CashFlowType.COUPON ? "Coupon"
                        : cf.type() == CashFlowType.PRINCIPAL ? "Redemption" : "Coupon + Redemption";
                events.add(new EventView(cf.paymentDate(), h.terms().bondId(), h.name(), kind, round(cf.amount() * h.notional() / 100.0, 2)));
                if (events.stream().filter(e -> e.bondId().equals(h.terms().bondId())).count() >= 2) break;
            }
        }
        events.sort(Comparator.comparing(EventView::date));

        return new DashboardView(asOf, CURRENCY, EngineInfo.ENGINE_VERSION, kpis, perf, slices(byType, mv), slices(byMat, mv),
                marketWatch(path), holdings, events.subList(0, Math.min(6, events.size())), recent, warnings);
    }

    private static Valued find(List<Valued> list, Holding h) {
        return list.stream().filter(v -> v.h() == h).findFirst().orElse(null);
    }

    /** Per-100 cash paid by the bond in (from, to]. */
    private double cashReceived(Holding h, LocalDate from, LocalDate to) {
        double sum = 0;
        for (CashFlow cf : CashFlowGenerator.generate(Bond.of(h.terms()), calendars.apply(h.terms().calendar()))) {
            if (cf.paymentDate().isAfter(from) && !cf.paymentDate().isAfter(to)) sum += cf.amount();
        }
        return sum;
    }

    /** INR zero curve pillars (sample snapshot) with the same simulated shift path as sparkline history. */
    static List<CurveQuote> marketWatch(double[] path) {
        String[] labels = {"3M", "1Y", "2Y", "5Y", "10Y", "30Y"};
        int[] days = {91, 365, 730, 1825, 3650, 10950};
        List<CurveQuote> out = new ArrayList<>();
        for (int k = 0; k < labels.length; k++) {
            double t = days[k] / 365.0;
            double base = 0.0650 + 0.0120 * (1 - Math.exp(-t / 5.0)); // matches datasets SAMPLE-UPWARD shape
            double beta = 1.15 - 0.06 * k;                             // the short end moves more than the long end
            List<Double> spark = new ArrayList<>();
            for (int i = WEEKS - 25; i <= WEEKS; i++) spark.add(round((base + beta * path[i]) * 100, 4));
            double now = base;
            double weekAgo = base + beta * path[WEEKS - 1];
            out.add(new CurveQuote(labels[k], days[k], round(now, 6), round((now - weekAgo) * 10_000, 2), spark));
        }
        return out;
    }

    /** Pillars used by {@link #marketWatch} as a curve, for clients that want to upload it. */
    public static List<CurvePoint> curvePoints() {
        List<CurvePoint> pts = new ArrayList<>();
        for (int d : new int[]{1, 91, 365, 730, 1825, 3650, 10950}) {
            double t = d / 365.0;
            pts.add(new CurvePoint(d, round(0.0650 + 0.0120 * (1 - Math.exp(-t / 5.0)), 8)));
        }
        return pts;
    }

    private static List<Slice> slices(Map<String, Double> m, double total) {
        List<Slice> out = new ArrayList<>();
        m.forEach((k, v) -> out.add(new Slice(k, round(v, 2), total > 0 ? round(v / total, 6) : 0)));
        return out;
    }

    private static double pct(double now, double before) {
        return before == 0 ? 0 : round((now / before - 1) * 100, 4);
    }

    static double round(double v, int dp) {
        if (!Double.isFinite(v)) {
            throw new EngineException.InvariantViolationException("non-finite dashboard value");
        }
        return BigDecimal.valueOf(v).setScale(dp, java.math.RoundingMode.HALF_EVEN).doubleValue();
    }
}
