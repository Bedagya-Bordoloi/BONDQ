package com.yubiquant.engine.instrument;

import com.yubiquant.engine.calendar.HolidayCalendar;
import com.yubiquant.engine.cashflow.CashFlow;
import com.yubiquant.engine.cashflow.CashFlowGenerator;
import com.yubiquant.engine.cashflow.CashFlowType;
import com.yubiquant.engine.pricing.Compounding;
import com.yubiquant.engine.pricing.NumericPolicy;
import com.yubiquant.engine.pricing.PricingContext;
import com.yubiquant.engine.pricing.YieldSolver;
import com.yubiquant.engine.trace.CalculationTrace;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Computes Yield-to-Call (YTC), Yield-to-Put (YTP), and Yield-to-Worst (YTW)
 * by truncating the contractual cashflow schedule at each exercise date and
 * substituting the exercise redemption price (per 100 face).
 */
public final class YieldToCallCalculator {

    private YieldToCallCalculator() {}

    public record OptionYield(LocalDate exerciseDate, BigDecimal exercisePricePer100, BigDecimal yield) {}

    public static Optional<OptionYield> yieldToNextCall(
            InstrumentMaster instrument,
            double marketCleanPricePer100,
            LocalDate settlement,
            HolidayCalendar calendar,
            Compounding compounding) {
        return firstFutureExercise(instrument.callSchedule(), settlement)
                .map(entry -> solveForExercise(instrument.terms(), marketCleanPricePer100, settlement, calendar, compounding, entry));
    }

    public static Optional<OptionYield> yieldToNextPut(
            InstrumentMaster instrument,
            double marketCleanPricePer100,
            LocalDate settlement,
            HolidayCalendar calendar,
            Compounding compounding) {
        return firstFutureExercise(instrument.putSchedule(), settlement)
                .map(entry -> solveForExercise(instrument.terms(), marketCleanPricePer100, settlement, calendar, compounding, entry));
    }

    public static BigDecimal yieldToWorst(
            InstrumentMaster instrument,
            double marketCleanPricePer100,
            LocalDate settlement,
            HolidayCalendar calendar,
            Compounding compounding) {
        Bond bond = Bond.of(instrument.terms());
        List<CashFlow> fullFlows = CashFlowGenerator.generate(bond, calendar);
        PricingContext fullCtx = PricingContext.build(instrument.terms(), fullFlows, settlement);
        double ytm = YieldSolver.solve(fullCtx, BigDecimal.valueOf(marketCleanPricePer100),
                YieldSolver.PriceType.CLEAN, compounding, new CalculationTrace()).yield();
        BigDecimal worst = NumericPolicy.round(ytm, NumericPolicy.YIELD_SCALE);
        for (CallPutScheduleEntry call : instrument.callSchedule()) {
            if (call.exerciseDate().isAfter(settlement)) {
                BigDecimal ytc = solveForExercise(instrument.terms(), marketCleanPricePer100, settlement, calendar, compounding, call).yield();
                if (ytc.compareTo(worst) < 0) {
                    worst = ytc;
                }
            }
        }
        return worst;
    }

    private static Optional<CallPutScheduleEntry> firstFutureExercise(List<CallPutScheduleEntry> schedule, LocalDate settlement) {
        return schedule.stream()
                .filter(e -> e.exerciseDate().isAfter(settlement))
                .min(Comparator.comparing(CallPutScheduleEntry::exerciseDate));
    }

    private static OptionYield solveForExercise(
            BondTerms terms,
            double marketCleanPricePer100,
            LocalDate settlement,
            HolidayCalendar calendar,
            Compounding compounding,
            CallPutScheduleEntry entry) {
        BondTerms truncated = new BondTerms(
                terms.bondId(),
                terms.type(),
                terms.faceValue(),
                terms.couponRate(),
                terms.frequency(),
                terms.issueDate(),
                entry.exerciseDate(),
                terms.dayCount(),
                terms.businessDayConvention(),
                terms.calendar(),
                terms.eomRule(),
                terms.adjustAccrual(),
                terms.firstCouponDate() != null && terms.firstCouponDate().isBefore(entry.exerciseDate()) ? terms.firstCouponDate() : null,
                terms.lastRegularDate() != null && terms.lastRegularDate().isBefore(entry.exerciseDate()) ? terms.lastRegularDate() : null,
                terms.exCouponDays(),
                terms.floatingSpread(),
                terms.lastResetRate()
        );
        Bond truncatedBond = Bond.of(truncated);
        List<CashFlow> baseFlows = CashFlowGenerator.generate(truncatedBond, calendar);
        double callRedemptionPer100 = entry.exercisePricePer100().doubleValue();

        List<CashFlow> adjusted = new ArrayList<>(baseFlows.size());
        for (CashFlow cf : baseFlows) {
            if (cf.type() == CashFlowType.PRINCIPAL) {
                adjusted.add(new CashFlow(
                        cf.accrualStart(), cf.accrualEnd(), cf.paymentDate(),
                        cf.yearFraction(), cf.rate(), cf.couponAmount(), callRedemptionPer100,
                        CashFlowType.PRINCIPAL, cf.stub(), cf.stubRule(), cf.referenceStart(), cf.referenceEnd()));
            } else {
                adjusted.add(cf);
            }
        }
        PricingContext ctx = PricingContext.build(truncated, adjusted, settlement);
        double ytc = YieldSolver.solve(ctx, BigDecimal.valueOf(marketCleanPricePer100),
                YieldSolver.PriceType.CLEAN, compounding, new CalculationTrace()).yield();
        return new OptionYield(entry.exerciseDate(), entry.exercisePricePer100(),
                NumericPolicy.round(ytc, NumericPolicy.YIELD_SCALE));
    }
}
