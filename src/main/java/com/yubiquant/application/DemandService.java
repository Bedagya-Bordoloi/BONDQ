package com.yubiquant.application;

import com.yubiquant.application.model.Requests.DemandClearRequest;
import com.yubiquant.application.model.Requests.DemandFitRequest;
import com.yubiquant.application.model.Responses.ClearResponse;
import com.yubiquant.application.model.Responses.FitResponse;
import com.yubiquant.engine.demand.ClearingPriceSolver;
import com.yubiquant.engine.demand.ElasticityEstimator;
import com.yubiquant.engine.demand.ElasticityFit;
import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.pricing.Compounding;
import com.yubiquant.engine.pricing.NumericPolicy;
import com.yubiquant.engine.pricing.ParCoupon;
import com.yubiquant.engine.pricing.PricingContext;
import com.yubiquant.engine.pricing.YieldSolver;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;

import static com.yubiquant.engine.pricing.NumericPolicy.round;

/** Layer B elasticity: fit a constant-elasticity demand curve and solve for the clearing price. */
@Service
public class DemandService {
    private final ValuationService valuations;
    private final CalendarRegistry calendars;
    private final double defaultMinRSquared;

    public DemandService(ValuationService valuations, CalendarRegistry calendars, BondqProperties props) {
        this.valuations = valuations;
        this.calendars = calendars;
        this.defaultMinRSquared = props.demand().minRSquared();
    }

    public FitResponse fit(DemandFitRequest r) {
        ElasticityFit f = ElasticityEstimator.fit(r.rows(), r.minRSquared() == null ? defaultMinRSquared : r.minRSquared());
        int s = NumericPolicy.ELASTICITY_SCALE;
        return new FitResponse(round(f.elasticity(), s), round(f.intercept(), 10), round(f.rSquared(), s),
                round(f.standardError(), s), f.n(), round(f.arcElasticity(), s));
    }

    public ClearResponse clear(DemandClearRequest r) {
        ElasticityFit fit = r.fit();
        if (!(fit.elasticity() > 0) || !Double.isFinite(fit.intercept())) {
            throw new EngineException.FitRejectedException("fit must have positive elasticity and a finite intercept");
        }
        ClearingPriceSolver.ClearingResult cr = ClearingPriceSolver.solve(fit, r.supply(), r.minSize());
        BigDecimal impliedYield = null;
        BigDecimal parCoupon = null;
        if (r.templateTerms() != null) {
            if (r.settlementDate() == null) {
                throw new EngineException.InvalidTermsException("settlementDate is required with templateTerms");
            }
            Compounding comp = r.compounding() == null ? Compounding.PERIODIC : r.compounding();
            PricingContext ctx = valuations.context(r.templateTerms(), r.settlementDate());
            double y = YieldSolver.solve(ctx, BigDecimal.valueOf(cr.clearingPrice()), YieldSolver.PriceType.CLEAN, comp, null).yield();
            impliedYield = round(y, NumericPolicy.YIELD_SCALE);
            parCoupon = round(ParCoupon.solve(r.templateTerms(), calendars.get(r.templateTerms().calendar()), r.settlementDate(), y, comp),
                    NumericPolicy.YIELD_SCALE);
        }
        int p = NumericPolicy.PRICE_SCALE;
        return new ClearResponse(round(cr.clearingPrice(), p), round(cr.quantityAtClearing(), 6), round(cr.proceedsMaxPrice(), p),
                round(cr.proceedsMaxQuantity(), 6), impliedYield, parCoupon);
    }
}
