package com.yubiquant.application;

import com.yubiquant.application.model.Requests.CashflowRequest;
import com.yubiquant.application.model.Requests.CurvePriceRequest;
import com.yubiquant.application.model.Requests.PriceRequest;
import com.yubiquant.application.model.Requests.RiskRequest;
import com.yubiquant.application.model.Requests.YieldRequest;
import com.yubiquant.application.model.Responses.CashFlowView;
import com.yubiquant.application.model.Responses.CashflowResponse;
import com.yubiquant.application.model.Responses.CurvePriceResponse;
import com.yubiquant.application.model.Responses.PriceResponse;
import com.yubiquant.application.model.Responses.RiskResponse;
import com.yubiquant.application.model.Responses.ShockRow;
import com.yubiquant.application.model.Responses.YieldResponse;
import com.yubiquant.engine.EngineInfo;
import com.yubiquant.engine.cashflow.CashFlow;
import com.yubiquant.engine.cashflow.CashFlowGenerator;
import com.yubiquant.engine.curve.DiscountCurve;
import com.yubiquant.engine.curve.ForwardRateCalculator;
import com.yubiquant.engine.instrument.Bond;
import com.yubiquant.engine.instrument.BondTerms;
import com.yubiquant.engine.instrument.FloatingRateBond;
import com.yubiquant.engine.instrument.TermsHasher;
import com.yubiquant.engine.pricing.CurvePricer;
import com.yubiquant.engine.pricing.NumericPolicy;
import com.yubiquant.engine.pricing.PriceFromYield;
import com.yubiquant.engine.pricing.PriceResult;
import com.yubiquant.engine.pricing.PricingContext;
import com.yubiquant.engine.pricing.YieldSolver;
import com.yubiquant.engine.risk.RiskBundle;
import com.yubiquant.engine.risk.RiskCalculator;
import com.yubiquant.engine.risk.ShockScenario;
import com.yubiquant.engine.trace.CalculationTrace;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

import static com.yubiquant.engine.pricing.NumericPolicy.round;

/**
 * Orchestrates engine calls. Each public valuation method = pure compute (also used by replay and batch)
 * + one append-only audit record.
 */
@Service
public class ValuationService {
    private final CalendarRegistry calendars;
    private final ScheduleCache schedules;
    private final AuditService audit;
    private final CurveService curves;

    public ValuationService(CalendarRegistry calendars, ScheduleCache schedules, AuditService audit, CurveService curves) {
        this.calendars = calendars;
        this.schedules = schedules;
        this.audit = audit;
        this.curves = curves;
    }

    public CashflowResponse cashflows(CashflowRequest r) {
        Bond b = Bond.of(r.terms());
        List<CashFlowView> views = schedules.flows(b).stream().map(ValuationService::view).toList();
        return new CashflowResponse(r.terms().bondId(), TermsHasher.hash(r.terms()), EngineInfo.ENGINE_VERSION, views.size(), views);
    }

    private static CashFlowView view(CashFlow cf) {
        return new CashFlowView(cf.accrualStart(), cf.accrualEnd(), cf.paymentDate(), round(cf.yearFraction(), 12),
                round(cf.rate(), NumericPolicy.YIELD_SCALE), round(cf.couponAmount(), NumericPolicy.PRICE_SCALE),
                round(cf.principalAmount(), NumericPolicy.PRICE_SCALE), round(cf.amount(), NumericPolicy.PRICE_SCALE),
                cf.type(), cf.stub(), cf.stubRule());
    }

    public PricingContext context(BondTerms terms, LocalDate settlement) {
        Bond b = Bond.of(terms);
        return PricingContext.build(terms, schedules.flows(b), settlement);
    }

    // ---- price ----
    public PriceResponse price(PriceRequest r) {
        CalculationTrace trace = new CalculationTrace();
        PriceResponse out = computePrice(r, trace);
        return audit.record(ValuationKind.PRICE, r, r.terms(), null, r.settlementDate(), out, trace);
    }

    public PriceResponse computePrice(PriceRequest r, CalculationTrace trace) {
        PricingContext ctx = context(r.terms(), r.settlementDate());
        PriceResult p = PriceFromYield.price(ctx, r.yield(), r.effectiveCompounding(), trace);
        return new PriceResponse(null, r.terms().bondId(), p.dirty(), p.clean(), p.accrued(),
                round(r.yield(), NumericPolicy.YIELD_SCALE), r.effectiveCompounding(), EngineInfo.ENGINE_VERSION);
    }

    // ---- yield ----
    public YieldResponse yield(YieldRequest r) {
        CalculationTrace trace = new CalculationTrace();
        YieldResponse out = computeYield(r, trace);
        return audit.record(ValuationKind.YIELD, r, r.terms(), null, r.settlementDate(), out, trace);
    }

    public YieldResponse computeYield(YieldRequest r, CalculationTrace trace) {
        PricingContext ctx = context(r.terms(), r.settlementDate());
        boolean clean = r.cleanPrice() != null;
        YieldSolver.YieldResult y = YieldSolver.solve(ctx, clean ? r.cleanPrice() : r.dirtyPrice(),
                clean ? YieldSolver.PriceType.CLEAN : YieldSolver.PriceType.DIRTY, r.effectiveCompounding(), trace);
        return new YieldResponse(null, r.terms().bondId(), round(y.yield(), NumericPolicy.YIELD_SCALE), y.iterations(),
                round(y.targetDirty(), NumericPolicy.PRICE_SCALE), round(ctx.accrued(), NumericPolicy.ACCRUED_SCALE),
                r.effectiveCompounding(), EngineInfo.ENGINE_VERSION);
    }

    // ---- risk ----
    public RiskResponse risk(RiskRequest r) {
        CalculationTrace trace = new CalculationTrace();
        RiskResponse out = computeRisk(r, trace);
        return audit.record(ValuationKind.RISK, r, r.terms(), null, r.settlementDate(), out, trace);
    }

    public RiskResponse computeRisk(RiskRequest r, CalculationTrace trace) {
        PricingContext ctx = context(r.terms(), r.settlementDate());
        BigDecimal notional = r.notional() == null ? r.terms().faceValue() : r.notional();
        RiskBundle rb = RiskCalculator.compute(ctx, r.yield(), r.effectiveCompounding(), notional, trace);
        int s = NumericPolicy.RISK_SCALE;
        List<ShockRow> shocks = rb.shockTable().scenarios().stream()
                .map((ShockScenario sc) -> new ShockRow(sc.shockBp(), round(sc.fullPrice(), s), round(sc.estimatedPrice(), s), round(sc.error(), s)))
                .toList();
        return new RiskResponse(null, r.terms().bondId(), round(rb.yield(), NumericPolicy.YIELD_SCALE),
                round(rb.dirtyPrice(), NumericPolicy.PRICE_SCALE), round(rb.macaulayDuration(), s), round(rb.modifiedDuration(), s),
                round(rb.convexity(), s), round(rb.dv01(), s), round(rb.dv01Notional(), s), round(rb.dv01FiniteDifference(), s),
                round(rb.yieldElasticityOfPrice(), NumericPolicy.ELASTICITY_SCALE), shocks, r.effectiveCompounding(),
                EngineInfo.ENGINE_VERSION);
    }

    // ---- curve price ----
    public CurvePriceResponse priceFromCurve(CurvePriceRequest r) {
        CalculationTrace trace = new CalculationTrace();
        CurvePriceResponse out = computeCurvePrice(r, trace);
        return audit.record(ValuationKind.CURVE_PRICE, r, r.terms(), r.curveVersionId(), r.settlementDate(), out, trace);
    }

    public CurvePriceResponse computeCurvePrice(CurvePriceRequest r, CalculationTrace trace) {
        DiscountCurve curve = curves.priceable(r.curveVersionId(), r.interpolation(), r.allowFlatExtrapolation());
        CurvePricer.checkCompounding(r.compounding(), curve);
        Bond b = Bond.of(r.terms());
        List<CashFlow> flows = b instanceof FloatingRateBond
                ? CashFlowGenerator.generate(b, calendars.get(r.terms().calendar()),
                        ForwardRateCalculator.projector(curve, r.terms().lastResetRate()))
                : schedules.flows(b);
        PricingContext ctx = PricingContext.build(r.terms(), flows, r.settlementDate());
        CurvePricer.CurvePriceResult res = CurvePricer.price(ctx, curve, r.marketDirtyPrice(), trace);
        return new CurvePriceResponse(null, r.terms().bondId(), curve.snapshot().versionId(), res.price().dirty(),
                res.price().clean(), res.price().accrued(),
                res.zSpread() == null ? null : round(res.zSpread(), NumericPolicy.YIELD_SCALE), res.zIterations(),
                res.extrapolated(), EngineInfo.ENGINE_VERSION);
    }
}
