package com.yubiquant.engine.lifecycle;

import com.yubiquant.engine.calendar.HolidayCalendar;
import com.yubiquant.engine.cashflow.CashFlow;
import com.yubiquant.engine.cashflow.CashFlowGenerator;
import com.yubiquant.engine.cashflow.CashFlowType;
import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.instrument.Bond;
import com.yubiquant.engine.instrument.BondTerms;
import com.yubiquant.engine.pricing.CurvePricer;
import com.yubiquant.engine.pricing.NumericPolicy;
import com.yubiquant.engine.pricing.PriceFromYield;
import com.yubiquant.engine.pricing.PriceResult;
import com.yubiquant.engine.pricing.PricingContext;
import com.yubiquant.engine.pricing.YieldSolver;
import com.yubiquant.engine.trace.CalculationTrace;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;

/**
 * Complete bond investment lifecycle simulator:
 * entry transaction -> coupon schedule & reinvestment -> maturity/early exit valuation ->
 * tax calculation -> XIRR -> conservation invariants.
 */
public final class LifecycleSimulator {

    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final int AMT_SCALE = 4;

    private LifecycleSimulator() {}

    public static LifecycleResult simulate(LifecycleRequest req, HolidayCalendar calendar) {
        BondTerms terms = req.instrument().terms();
        Bond bond = Bond.of(terms);
        List<CashFlow> contractualFlows = CashFlowGenerator.generate(bond, calendar);
        CalculationTrace trace = new CalculationTrace()
                .add("instrument", req.instrument().instrumentId())
                .add("purchaseDate", req.purchaseDate().toString())
                .add("exitDate", req.exitDate().toString())
                .add("exitMode", req.exitMode().name());

        List<String> warnings = new ArrayList<>();
        if (req.instrument().isCallable() || req.instrument().isPuttable()) {
            warnings.add("Instrument has embedded call/put schedule; lifecycle simulation models contractual maturity/exit without option exercise probability.");
        }

        // 1. Entry valuation
        PricingContext entryCtx = PricingContext.build(terms, contractualFlows, req.purchaseDate());
        PriceResult entryPrice;
        double entryYieldVal;
        if (req.entryYield() != null) {
            entryYieldVal = req.entryYield();
            entryPrice = PriceFromYield.price(entryCtx, entryYieldVal, req.compounding(), trace);
        } else {
            double clean = req.entryCleanPricePer100();
            entryYieldVal = YieldSolver.solve(entryCtx, BigDecimal.valueOf(clean),
                    YieldSolver.PriceType.CLEAN, req.compounding(), trace).yield();
            entryPrice = PriceFromYield.price(entryCtx, entryYieldVal, req.compounding(), trace);
        }
        // Invariant: dirty == clean + accrued
        if (entryPrice.dirty().subtract(entryPrice.clean().add(entryPrice.accrued())).abs().compareTo(new BigDecimal("0.00000002")) > 0) {
            throw new EngineException.InvariantViolationException("Entry dirty != clean + accrued");
        }

        BigDecimal faceScale = req.faceValuePurchased().divide(HUNDRED, 10, RoundingMode.HALF_EVEN);
        BigDecimal entrySettlement = roundAmt(entryPrice.dirty().multiply(faceScale));
        TransactionCosts.CostBreakdown entryCharges = req.entryCosts().compute(entrySettlement, true);
        BigDecimal totalAcquisitionCost = entrySettlement.add(entryCharges.totalCharges());

        LifecycleResult.EntrySummary entrySummary = new LifecycleResult.EntrySummary(
                entryPrice.clean(),
                entryPrice.accrued(),
                entryPrice.dirty(),
                NumericPolicy.round(entryYieldVal, NumericPolicy.YIELD_SCALE),
                entrySettlement,
                entryCharges,
                totalAcquisitionCost
        );
        trace.add("entryDirtyPer100", entryPrice.dirty().toPlainString())
                .add("entrySettlement", entrySettlement.toPlainString())
                .add("totalAcquisitionCost", totalAcquisitionCost.toPlainString());

        // 2. Intermediate coupon cashflows & reinvestment
        // Note: CashFlow.amount() is per 100 face!
        List<LifecycleResult.LifecycleEvent> timeline = new ArrayList<>();
        timeline.add(new LifecycleResult.LifecycleEvent(
                req.purchaseDate(), "ENTRY_PURCHASE", entrySettlement.negate(), BigDecimal.ZERO,
                totalAcquisitionCost.negate(), "REALIZED"));

        List<DatedCashFlow> xirrFlows = new ArrayList<>();
        xirrFlows.add(new DatedCashFlow(req.purchaseDate(), totalAcquisitionCost.negate(), "ENTRY"));

        BigDecimal totalCouponIncome = BigDecimal.ZERO;
        BigDecimal totalReinvestmentIncome = BigDecimal.ZERO;

        for (CashFlow cf : contractualFlows) {
            if (cf.couponAmount() <= 0.0) {
                continue;
            }
            boolean afterPurchase = cf.paymentDate().isAfter(req.purchaseDate());
            boolean onOrBeforeExit = !cf.paymentDate().isAfter(req.exitDate());
            if (!afterPurchase || !onOrBeforeExit) {
                continue;
            }
            if (terms.exCouponDays() > 0 && !req.purchaseDate().isBefore(cf.paymentDate().minusDays(terms.exCouponDays()))) {
                continue;
            }

            BigDecimal couponAmt = roundAmt(BigDecimal.valueOf(cf.couponAmount()).multiply(faceScale));
            totalCouponIncome = totalCouponIncome.add(couponAmt);

            BigDecimal reinvestEarned = BigDecimal.ZERO;
            if (req.reinvestment().reinvestCoupons() && cf.paymentDate().isBefore(req.exitDate())) {
                double yearsToExit = ChronoUnit.DAYS.between(cf.paymentDate(), req.exitDate()) / 365.0;
                double r = req.reinvestment().annualReinvestmentRate().doubleValue();
                double factor = req.reinvestment().compoundAnnually()
                        ? Math.pow(1.0 + r, yearsToExit) - 1.0
                        : r * yearsToExit;
                reinvestEarned = roundAmt(couponAmt.multiply(BigDecimal.valueOf(factor)));
                totalReinvestmentIncome = totalReinvestmentIncome.add(reinvestEarned);
            }

            String status = cf.paymentDate().isAfter(LocalDate.now()) ? "PROJECTED" : "REALIZED";
            timeline.add(new LifecycleResult.LifecycleEvent(
                    cf.paymentDate(), "COUPON", couponAmt, reinvestEarned, couponAmt, status));
            xirrFlows.add(new DatedCashFlow(cf.paymentDate(), couponAmt, "COUPON"));
        }

        // 3. Exit / Maturity valuation
        LifecycleResult.ExitSummary exitSummary;
        String exitSource;
        if (req.exitDate().equals(terms.maturityDate()) || req.exitMode() == LifecycleRequest.ExitMode.HOLD_TO_MATURITY) {
            BigDecimal redemptionPer100 = req.instrument().redemptionAmountPer100();
            BigDecimal grossRedemption = roundAmt(redemptionPer100.multiply(faceScale));
            TransactionCosts.CostBreakdown exitCharges = req.exitCosts().compute(grossRedemption, false);
            BigDecimal netExit = grossRedemption.subtract(exitCharges.totalCharges());
            exitSource = "CONTRACTUAL_MATURITY_REDEMPTION";
            exitSummary = new LifecycleResult.ExitSummary(
                    redemptionPer100, BigDecimal.ZERO, redemptionPer100,
                    BigDecimal.ZERO, grossRedemption, exitCharges, netExit);
        } else {
            PricingContext exitCtx = PricingContext.build(terms, contractualFlows, req.exitDate());
            PriceResult exitPrice;
            double exitYieldVal;
            switch (req.exitMode()) {
                case EARLY_SALE_BY_CURVE -> {
                    if (req.exitCurve() == null) {
                        throw new IllegalArgumentException("exitCurve is required for EARLY_SALE_BY_CURVE");
                    }
                    CurvePricer.CurvePriceResult cpr = CurvePricer.price(exitCtx, req.exitCurve(), null, trace);
                    PriceResult baseCurvePrice = cpr.price();
                    if (req.exitSpreadShiftBps() != null && req.exitSpreadShiftBps() != 0.0) {
                        double impliedY = YieldSolver.solve(exitCtx, baseCurvePrice.dirty(),
                                YieldSolver.PriceType.DIRTY, req.compounding(), trace).yield();
                        exitYieldVal = impliedY + req.exitSpreadShiftBps() / 10_000.0;
                        exitPrice = PriceFromYield.price(exitCtx, exitYieldVal, req.compounding(), trace);
                    } else {
                        exitPrice = baseCurvePrice;
                        exitYieldVal = YieldSolver.solve(exitCtx, exitPrice.dirty(),
                                YieldSolver.PriceType.DIRTY, req.compounding(), trace).yield();
                    }
                    exitSource = "ENGINE_CURVE_VALUATION(" + req.exitCurve().snapshot().versionId() + ")";
                }
                case EARLY_SALE_MANUAL_PRICE -> {
                    if (req.manualExitCleanPricePer100() == null) {
                        throw new IllegalArgumentException("manualExitCleanPricePer100 is required for EARLY_SALE_MANUAL_PRICE");
                    }
                    double clean = req.manualExitCleanPricePer100();
                    exitYieldVal = YieldSolver.solve(exitCtx, BigDecimal.valueOf(clean),
                            YieldSolver.PriceType.CLEAN, req.compounding(), trace).yield();
                    exitPrice = PriceFromYield.price(exitCtx, exitYieldVal, req.compounding(), trace);
                    exitSource = "USER_SUPPLIED_MANUAL_PRICE";
                    warnings.add("Exit valuation uses a manually supplied clean price rather than a market curve.");
                }
                case EARLY_SALE_BY_YIELD, HOLD_TO_MATURITY -> {
                    double y = req.exitYield() != null ? req.exitYield() : entryYieldVal;
                    if (req.exitSpreadShiftBps() != null) {
                        y += req.exitSpreadShiftBps() / 10_000.0;
                    }
                    exitYieldVal = y;
                    exitPrice = PriceFromYield.price(exitCtx, exitYieldVal, req.compounding(), trace);
                    exitSource = "ENGINE_YIELD_VALUATION";
                }
                default -> throw new IllegalStateException("Unexpected exitMode: " + req.exitMode());
            }
            BigDecimal grossSale = roundAmt(exitPrice.dirty().multiply(faceScale));
            TransactionCosts.CostBreakdown exitCharges = req.exitCosts().compute(grossSale, false);
            BigDecimal netExit = grossSale.subtract(exitCharges.totalCharges());
            exitSummary = new LifecycleResult.ExitSummary(
                    exitPrice.clean(),
                    exitPrice.accrued(),
                    exitPrice.dirty(),
                    NumericPolicy.round(exitYieldVal, NumericPolicy.YIELD_SCALE),
                    grossSale,
                    exitCharges,
                    netExit
            );
        }

        if (totalReinvestmentIncome.signum() > 0) {
            timeline.add(new LifecycleResult.LifecycleEvent(
                    req.exitDate(), "REINVESTMENT_INCOME", totalReinvestmentIncome, BigDecimal.ZERO,
                    totalReinvestmentIncome, "PROJECTED"));
            xirrFlows.add(new DatedCashFlow(req.exitDate(), totalReinvestmentIncome, "REINVESTMENT"));
        }

        timeline.add(new LifecycleResult.LifecycleEvent(
                req.exitDate(),
                req.exitDate().equals(terms.maturityDate()) ? "MATURITY_REDEMPTION" : "EARLY_EXIT_SALE",
                exitSummary.grossExitAmount(),
                BigDecimal.ZERO,
                exitSummary.netExitProceeds(),
                req.exitDate().isAfter(LocalDate.now()) ? "PROJECTED" : "REALIZED"));

        BigDecimal capitalGainLoss = exitSummary.grossExitAmount().subtract(entrySummary.settlementAmount());
        TaxBreakdown tax = TaxEngine.compute(
                req.instrument(),
                req.taxProfile(),
                req.purchaseDate(),
                req.exitDate(),
                totalCouponIncome,
                totalReinvestmentIncome,
                capitalGainLoss);

        BigDecimal exitAfterTax = exitSummary.netExitProceeds().subtract(tax.totalTax());
        xirrFlows.add(new DatedCashFlow(req.exitDate(), exitAfterTax, "EXIT_NET_OF_TAX"));

        XirrSolver.XirrResult xirr = XirrSolver.solve(xirrFlows);

        BigDecimal totalTxCosts = entrySummary.charges().totalCharges().add(exitSummary.charges().totalCharges());
        BigDecimal grossProfit = totalCouponIncome.add(totalReinvestmentIncome).add(capitalGainLoss);
        BigDecimal netProfit = grossProfit.subtract(totalTxCosts).subtract(tax.totalTax());

        BigDecimal cashCheck = totalCouponIncome.add(totalReinvestmentIncome)
                .add(exitSummary.netExitProceeds())
                .subtract(totalAcquisitionCost)
                .subtract(tax.totalTax());
        if (netProfit.subtract(cashCheck).abs().compareTo(new BigDecimal("0.01")) > 0) {
            throw new EngineException.InvariantViolationException(
                    "Lifecycle conservation invariant violated: netProfit=" + netProfit + " vs cashCheck=" + cashCheck);
        }

        BigDecimal hprPct = totalAcquisitionCost.signum() > 0
                ? grossProfit.divide(totalAcquisitionCost, 8, RoundingMode.HALF_EVEN).multiply(HUNDRED)
                : BigDecimal.ZERO;
        BigDecimal netReturnPct = totalAcquisitionCost.signum() > 0
                ? netProfit.divide(totalAcquisitionCost, 8, RoundingMode.HALF_EVEN).multiply(HUNDRED)
                : BigDecimal.ZERO;

        double years = Math.max(1.0 / 365.0, ChronoUnit.DAYS.between(req.purchaseDate(), req.exitDate()) / 365.0);
        double netRatio = 1.0 + netReturnPct.divide(HUNDRED, 10, RoundingMode.HALF_EVEN).doubleValue();
        BigDecimal annualizedPct = netRatio > 0
                ? NumericPolicy.round((Math.pow(netRatio, 1.0 / years) - 1.0) * 100.0, 4)
                : BigDecimal.ZERO;

        LifecycleResult.ReturnDecomposition returns = new LifecycleResult.ReturnDecomposition(
                totalCouponIncome,
                totalReinvestmentIncome,
                capitalGainLoss,
                grossProfit,
                totalTxCosts,
                tax.totalTax(),
                netProfit,
                hprPct.setScale(4, RoundingMode.HALF_EVEN),
                annualizedPct,
                netReturnPct.setScale(4, RoundingMode.HALF_EVEN)
        );

        trace.add("couponIncome", totalCouponIncome.toPlainString())
                .add("reinvestmentIncome", totalReinvestmentIncome.toPlainString())
                .add("capitalGainLoss", capitalGainLoss.toPlainString())
                .add("totalTax", tax.totalTax().toPlainString())
                .add("netProfit", netProfit.toPlainString());

        return new LifecycleResult(
                req.instrument().instrumentId(),
                req.purchaseDate(),
                req.exitDate(),
                req.exitMode(),
                exitSource,
                req.faceValuePurchased(),
                entrySummary,
                exitSummary,
                returns,
                tax,
                xirr,
                List.copyOf(timeline),
                List.copyOf(warnings),
                trace
        );
    }

    private static BigDecimal roundAmt(BigDecimal v) {
        return v.setScale(AMT_SCALE, RoundingMode.HALF_EVEN);
    }
}
