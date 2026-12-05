package com.yubiquant.application.marketdata;

import com.yubiquant.application.marketdata.eod.NseMarketDataProvider;
import com.yubiquant.engine.calendar.WeekendOnlyCalendar;
import com.yubiquant.engine.cashflow.CashFlowGenerator;
import com.yubiquant.engine.daycount.DayCountConvention;
import com.yubiquant.engine.instrument.Bond;
import com.yubiquant.engine.instrument.BondTerms;
import com.yubiquant.engine.marketdata.CanonicalMarketObservation;
import com.yubiquant.engine.marketdata.MarketInstrument;
import com.yubiquant.engine.pricing.Compounding;
import com.yubiquant.engine.pricing.PriceFromYield;
import com.yubiquant.engine.pricing.PricingContext;
import com.yubiquant.engine.pricing.YieldSolver;
import com.yubiquant.engine.risk.RiskCalculator;
import com.yubiquant.engine.trace.CalculationTrace;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Priority 1 Financial Accuracy Audit Engine:
 * Validates BONDQ's pricing, yield solver, accrued interest, and risk formulas
 * against genuine NSE WDM and Corporate Bond EOD trade observations.
 */
public final class FinancialAccuracyAuditService {

    public record ErrorStats(
            int count,
            double meanAbsError,
            double medianAbsError,
            double rmse,
            double maxAbsError,
            String maxErrorIsin
    ) {
        public static ErrorStats empty() {
            return new ErrorStats(0, 0.0, 0.0, 0.0, 0.0, "");
        }
    }

    public record TradeAuditRow(
            String isin,
            LocalDate tradeDate,
            String sectype,
            double observedPrice,
            double observedYieldPct,
            double modelCleanPriceFromYield,
            double modelDirtyPriceFromYield,
            double accruedInterest,
            double modelYieldFromCleanPct,
            double cleanPriceAbsError,
            double yieldBpsError
    ) {}

    public record AuditReport(
            int totalTrades,
            int matchedToMaster,
            int unmatchedToMaster,
            int ineligibleOrIncompleteTerms,
            int pricedSuccessfully,
            int solverFailures,
            ErrorStats cleanPriceErrors,
            ErrorStats yieldBpsErrors,
            List<TradeAuditRow> sampleRows,
            Map<String, Integer> exclusionReasons
    ) {}

    private FinancialAccuracyAuditService() {}

    public static AuditReport auditObservations(
            List<CanonicalMarketObservation> trades,
            Map<String, MarketInstrument> instrumentsByIsin,
            int defaultSettlementDays) {

        int total = trades.size();
        int matched = 0;
        int unmatched = 0;
        int ineligible = 0;
        int priced = 0;
        int failures = 0;

        Map<String, Integer> reasons = new LinkedHashMap<>();
        List<TradeAuditRow> rows = new ArrayList<>();
        List<Double> priceErrs = new ArrayList<>();
        List<Double> yieldBpsErrs = new ArrayList<>();
        double maxPriceErr = -1.0;
        String maxPriceIsin = "";
        double maxYieldErr = -1.0;
        String maxYieldIsin = "";

        for (CanonicalMarketObservation obs : trades) {
            if (obs.isin() == null || obs.isin().isBlank()) {
                unmatched++;
                continue;
            }
            MarketInstrument inst = instrumentsByIsin.get(obs.isin());
            if (inst == null) {
                unmatched++;
                continue;
            }
            matched++;

            // Check required fields for independent fixed-rate valuation
            if (obs.lastTradedPrice() == null || obs.lastTradedPrice().signum() <= 0
                    || obs.lastTradedYield() == null || obs.lastTradedYield().signum() <= 0) {
                ineligible++;
                reasons.merge("missing_price_or_yield", 1, Integer::sum);
                continue;
            }
            if (inst.issueDate() == null || inst.maturityDate() == null) {
                ineligible++;
                reasons.merge("missing_issue_or_maturity_date", 1, Integer::sum);
                continue;
            }
            LocalDate settle = (obs.marketDate() != null ? obs.marketDate() : LocalDate.now()).plusDays(defaultSettlementDays);
            if (!inst.maturityDate().isAfter(settle)) {
                ineligible++;
                reasons.merge("matured_on_or_before_settlement", 1, Integer::sum);
                continue;
            }
            if (inst.couponRate() == null || inst.couponRate().signum() <= 0
                    || inst.couponFrequency() == null || inst.couponFrequency() <= 0) {
                ineligible++;
                reasons.merge("zero_coupon_or_missing_frequency", 1, Integer::sum);
                continue;
            }
            if (!List.of(1, 2, 4, 12).contains(inst.couponFrequency())) {
                ineligible++;
                reasons.merge("unsupported_frequency_" + inst.couponFrequency(), 1, Integer::sum);
                continue;
            }
            if (isPartlyPaidOrStrpp(inst.issueDesc())) {
                ineligible++;
                reasons.merge("partly_paid_missing_schedule", 1, Integer::sum);
                continue;
            }

            try {
                DayCountConvention dcc = "GS".equalsIgnoreCase(inst.sectype())
                        ? DayCountConvention.THIRTY_E_360
                        : DayCountConvention.ACT_365F;
                BondTerms terms = BondTerms.fixed(
                        inst.isin(),
                        inst.couponRate().doubleValue(),
                        inst.couponFrequency(),
                        inst.issueDate(),
                        inst.maturityDate(),
                        dcc
                );
                PricingContext ctx = PricingContext.build(
                        terms,
                        CashFlowGenerator.generate(Bond.of(terms), WeekendOnlyCalendar.INSTANCE),
                        settle
                );
                double obsYieldDec = obs.lastTradedYield().doubleValue();
                double obsPrice = obs.lastTradedPrice().doubleValue();

                // 1) Model price from observed YTM (periodic compounding matching NSE convention)
                var pr = PriceFromYield.price(ctx, obsYieldDec, Compounding.PERIODIC, new CalculationTrace());
                // 2) Model YTM from observed clean price
                double solvedYieldDec = YieldSolver.solve(
                        ctx, BigDecimal.valueOf(obsPrice), YieldSolver.PriceType.CLEAN,
                        Compounding.PERIODIC, new CalculationTrace()).yield();
                // Verify monotonicity / risk bundle sanity
                RiskCalculator.compute(ctx, solvedYieldDec, Compounding.PERIODIC, BigDecimal.valueOf(100), new CalculationTrace());

                double cleanErr = Math.abs(pr.clean().doubleValue() - obsPrice);
                double yBpsErr = Math.abs(solvedYieldDec - obsYieldDec) * 10_000.0;

                priceErrs.add(cleanErr);
                yieldBpsErrs.add(yBpsErr);
                if (cleanErr > maxPriceErr) {
                    maxPriceErr = cleanErr;
                    maxPriceIsin = inst.isin();
                }
                if (yBpsErr > maxYieldErr) {
                    maxYieldErr = yBpsErr;
                    maxYieldIsin = inst.isin();
                }

                priced++;
                rows.add(new TradeAuditRow(
                        inst.isin(),
                        obs.marketDate(),
                        inst.sectype(),
                        obsPrice,
                        obsYieldDec * 100.0,
                        pr.clean().doubleValue(),
                        pr.dirty().doubleValue(),
                        pr.accrued().doubleValue(),
                        solvedYieldDec * 100.0,
                        cleanErr,
                        yBpsErr
                ));
            } catch (Exception e) {
                failures++;
                reasons.merge("solver_exception_" + e.getClass().getSimpleName(), 1, Integer::sum);
            }
        }

        return new AuditReport(
                total, matched, unmatched, ineligible, priced, failures,
                computeStats(priceErrs, maxPriceIsin),
                computeStats(yieldBpsErrs, maxYieldIsin),
                rows,
                reasons
        );
    }

    private static boolean isPartlyPaidOrStrpp(String desc) {
        if (desc == null) return false;
        String u = " " + desc.toUpperCase(java.util.Locale.ROOT) + " ";
        return u.contains(" PP ") || u.contains("PARTLY PAID") || u.contains(" STRPP ");
    }

    private static ErrorStats computeStats(List<Double> errs, String maxIsin) {
        if (errs.isEmpty()) return ErrorStats.empty();
        List<Double> sorted = new ArrayList<>(errs);
        Collections.sort(sorted);
        double sum = 0.0;
        double sq = 0.0;
        for (double v : sorted) {
            sum += v;
            sq += v * v;
        }
        int n = sorted.size();
        double median = (n % 2 == 1) ? sorted.get(n / 2) : 0.5 * (sorted.get(n / 2 - 1) + sorted.get(n / 2));
        return new ErrorStats(
                n,
                sum / n,
                median,
                Math.sqrt(sq / n),
                sorted.get(n - 1),
                maxIsin
        );
    }
}
