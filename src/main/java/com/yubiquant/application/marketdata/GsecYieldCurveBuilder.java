package com.yubiquant.application.marketdata;

import com.yubiquant.application.CurveService;
import com.yubiquant.application.model.Requests.CurveUploadRequest;
import com.yubiquant.application.model.Responses.CurveResponse;
import com.yubiquant.engine.curve.CurvePoint;
import com.yubiquant.engine.curve.DiscountCurve;
import com.yubiquant.engine.curve.InterpolationMethod;
import com.yubiquant.engine.marketdata.CanonicalMarketObservation;
import com.yubiquant.engine.marketdata.DataQualityStatus;
import com.yubiquant.engine.marketdata.MarketInstrument;
import com.yubiquant.engine.pricing.Compounding;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * Priority 3 Yield Curve & Corporate Spread Engine Integration:
 * Filters eligible genuine NSE WDM Government Securities ({@code GS}) observations
 * without look-ahead bias, constructs a versioned benchmark curve in {@link CurveService},
 * and computes corporate-bond spreads with full provenance.
 */
@Service
public class GsecYieldCurveBuilder {

    public record ExcludedObservation(String isin, String reason) {}

    public record CurveBuildResult(
            CurveResponse curve,
            int totalCandidates,
            int eligibleNodes,
            List<UUID> inputObservationIds,
            List<ExcludedObservation> excluded,
            double minTenorYears,
            double maxTenorYears,
            double minRate,
            double maxRate,
            double maxAdjacentSlopeBpsPerYear
    ) {}

    public record CorporateSpreadResult(
            String isin,
            LocalDate asOfDate,
            String benchmarkCurveVersionId,
            List<UUID> inputObservationIds,
            double maturityYears,
            double observedCorpYieldPct,
            double benchmarkYieldPct,
            double observedSpreadBps,
            boolean extrapolated,
            Instant calculatedAt
    ) {}

    private final CanonicalMarketDataService canonical;
    private final CurveService curveService;

    public GsecYieldCurveBuilder(CanonicalMarketDataService canonical, CurveService curveService) {
        this.canonical = canonical;
        this.curveService = curveService;
    }

    public CurveBuildResult buildFromGenuineWdm(LocalDate asOfDate) {
        List<CanonicalMarketObservation> allObs = new ArrayList<>();
        // Collect all WDM GS observations up to asOfDate (strict anti-lookahead)
        List<MarketInstrument> gsInstruments = canonical.searchInstruments("GS", null, 500);
        Map<String, MarketInstrument> gsMap = new LinkedHashMap<>();
        for (MarketInstrument mi : gsInstruments) {
            gsMap.put(mi.isin(), mi);
            allObs.addAll(canonical.getHistory(mi.isin(), null, asOfDate));
        }

        List<ExcludedObservation> excluded = new ArrayList<>();
        Map<Long, CanonicalMarketObservation> bestByMaturityDays = new LinkedHashMap<>();
        Map<Long, MarketInstrument> instByMaturityDays = new LinkedHashMap<>();

        for (CanonicalMarketObservation obs : allObs) {
            String isin = obs.isin() != null ? obs.isin() : obs.instrumentId();
            if (obs.qualityStatus() == DataQualityStatus.REJECTED) {
                excluded.add(new ExcludedObservation(isin, "rejected_quality_status"));
                continue;
            }
            if (obs.marketDate() == null || obs.marketDate().isAfter(asOfDate)) {
                excluded.add(new ExcludedObservation(isin, "future_market_date_lookahead"));
                continue;
            }
            if (obs.lastTradedYield() == null || obs.lastTradedYield().doubleValue() < 0.045
                    || obs.lastTradedYield().doubleValue() > 0.12) {
                excluded.add(new ExcludedObservation(isin, "missing_or_outlier_gsec_yield"));
                continue;
            }
            MarketInstrument inst = gsMap.get(isin);
            if (inst == null || inst.maturityDate() == null || !inst.maturityDate().isAfter(asOfDate)) {
                excluded.add(new ExcludedObservation(isin, "matured_or_missing_maturity"));
                continue;
            }
            long days = ChronoUnit.DAYS.between(asOfDate, inst.maturityDate());
            CanonicalMarketObservation existing = bestByMaturityDays.get(days);
            if (existing == null) {
                bestByMaturityDays.put(days, obs);
                instByMaturityDays.put(days, inst);
            } else {
                // Keep latest marketDate, then higher tradedValueCr
                boolean replace = obs.marketDate().isAfter(existing.marketDate())
                        || (obs.marketDate().equals(existing.marketDate())
                            && val(obs) > val(existing));
                if (replace) {
                    excluded.add(new ExcludedObservation(existing.isin(), "duplicate_maturity_lower_liquidity"));
                    bestByMaturityDays.put(days, obs);
                    instByMaturityDays.put(days, inst);
                } else {
                    excluded.add(new ExcludedObservation(isin, "duplicate_maturity_lower_liquidity"));
                }
            }
        }

        List<Map.Entry<Long, CanonicalMarketObservation>> sorted = bestByMaturityDays.entrySet().stream()
                .sorted(Map.Entry.comparingByKey())
                .toList();

        List<CurvePoint> points = new ArrayList<>();
        List<UUID> obsIds = new ArrayList<>();
        double minR = Double.POSITIVE_INFINITY;
        double maxR = Double.NEGATIVE_INFINITY;
        double maxSlope = 0.0;

        for (int i = 0; i < sorted.size(); i++) {
            long days = sorted.get(i).getKey();
            CanonicalMarketObservation obs = sorted.get(i).getValue();
            double t = days / 365.0;
            // Convert semi-annual G-Sec YTM to continuous zero-equivalent: z_c = 2 * ln(1 + y/2)
            double ySa = obs.lastTradedYield().doubleValue();
            double zCont = 2.0 * Math.log(1.0 + ySa / 2.0);
            if (!points.isEmpty()) {
                CurvePoint prev = points.get(points.size() - 1);
                if (zCont * t < prev.zeroRate() * prev.timeYears()) {
                    String isin = obs.isin() != null ? obs.isin() : obs.instrumentId();
                    excluded.add(new ExcludedObservation(isin, "negative_implied_forward_rate_i11"));
                    continue;
                }
                if (t > prev.timeYears()) {
                    maxSlope = Math.max(maxSlope, Math.abs(zCont - prev.zeroRate()) * 10_000.0 / (t - prev.timeYears()));
                }
            }
            points.add(new CurvePoint((int) days, zCont));
            obsIds.add(obs.observationId());
            minR = Math.min(minR, zCont);
            maxR = Math.max(maxR, zCont);
        }

        CurveResponse curve = curveService.upload(new CurveUploadRequest(
                asOfDate,
                "NSE_WDM_GSEC_EOD",
                points,
                Compounding.CONTINUOUS
        ));

        return new CurveBuildResult(
                curve,
                allObs.size(),
                points.size(),
                obsIds,
                excluded,
                points.isEmpty() ? 0.0 : points.get(0).timeYears(),
                points.isEmpty() ? 0.0 : points.get(points.size() - 1).timeYears(),
                points.isEmpty() ? 0.0 : minR,
                points.isEmpty() ? 0.0 : maxR,
                maxSlope
        );
    }

    public CorporateSpreadResult computeCorporateSpread(String isin, LocalDate asOfDate) {
        CurveBuildResult curveRes = buildFromGenuineWdm(asOfDate);
        DiscountCurve discountCurve = curveService.priceable(
                curveRes.curve().versionId(), InterpolationMethod.LINEAR_ZERO, true);

        MarketInstrument inst = canonical.getInstrument(isin)
                .orElseThrow(() -> new IllegalArgumentException("Unknown ISIN: " + isin));
        List<CanonicalMarketObservation> hist = canonical.getHistory(isin, null, asOfDate);
        CanonicalMarketObservation obs = hist.stream()
                .filter(o -> o.lastTradedYield() != null && o.lastTradedYield().signum() > 0)
                .findFirst()
                .orElseThrow(() -> new IllegalArgumentException("No yield observation up to " + asOfDate + " for " + isin));

        double t = ChronoUnit.DAYS.between(asOfDate, inst.maturityDate()) / 365.0;
        boolean extrap = discountCurve.extrapolated(inst.maturityDate());
        double benchCont = discountCurve.zeroRate(t);
        // Convert continuous rate back to semi-annual equivalent for apples-to-apples spread comparison
        double benchSa = 2.0 * (Math.exp(benchCont / 2.0) - 1.0);
        double corpYield = obs.lastTradedYield().doubleValue();
        double spreadBps = (corpYield - benchSa) * 10_000.0;

        List<UUID> inputIds = new ArrayList<>(curveRes.inputObservationIds());
        inputIds.add(obs.observationId());

        return new CorporateSpreadResult(
                isin,
                asOfDate,
                curveRes.curve().versionId(),
                inputIds,
                t,
                corpYield * 100.0,
                benchSa * 100.0,
                spreadBps,
                extrap,
                Instant.now()
        );
    }

    private static double val(CanonicalMarketObservation o) {
        return o.tradedValueCr() != null ? o.tradedValueCr().doubleValue() : 0.0;
    }
}
