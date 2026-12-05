package com.yubiquant.engine.lifecycle;

import java.math.BigDecimal;
import java.math.RoundingMode;

/**
 * Explicit transaction cost parameters. All bps fields are in basis points (1 bp = 0.0001).
 */
public record TransactionCosts(
        BigDecimal brokerageBps,
        BigDecimal brokerageFlat,
        BigDecimal exchangeFeeBps,
        BigDecimal stampDutyBps,
        BigDecimal gstOnBrokerageRate,
        BigDecimal bidAskHalfSpreadBps,
        BigDecimal slippageBps
) {
    private static final BigDecimal TEN_THOUSAND = BigDecimal.valueOf(10_000);

    public record CostBreakdown(
            BigDecimal brokerage,
            BigDecimal exchangeFee,
            BigDecimal stampDuty,
            BigDecimal gst,
            BigDecimal bidAskCost,
            BigDecimal slippageCost,
            BigDecimal totalCharges
    ) {}

    public TransactionCosts {
        brokerageBps = nonNeg(brokerageBps);
        brokerageFlat = nonNeg(brokerageFlat);
        exchangeFeeBps = nonNeg(exchangeFeeBps);
        stampDutyBps = nonNeg(stampDutyBps);
        gstOnBrokerageRate = nonNeg(gstOnBrokerageRate);
        bidAskHalfSpreadBps = nonNeg(bidAskHalfSpreadBps);
        slippageBps = nonNeg(slippageBps);
    }

    public static TransactionCosts zero() {
        return new TransactionCosts(
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO);
    }

    public static TransactionCosts standardIndianInstitutional() {
        return new TransactionCosts(
                new BigDecimal("1.5"),
                BigDecimal.ZERO,
                new BigDecimal("0.25"),
                new BigDecimal("0.15"),
                new BigDecimal("0.18"),
                new BigDecimal("2.0"),
                new BigDecimal("0.5")
        );
    }

    public CostBreakdown compute(BigDecimal settlementAmount, boolean isBuy) {
        BigDecimal brok = round(settlementAmount.multiply(brokerageBps).divide(TEN_THOUSAND, 8, RoundingMode.HALF_EVEN)
                .add(brokerageFlat));
        BigDecimal exch = round(settlementAmount.multiply(exchangeFeeBps).divide(TEN_THOUSAND, 8, RoundingMode.HALF_EVEN));
        BigDecimal stamp = isBuy
                ? round(settlementAmount.multiply(stampDutyBps).divide(TEN_THOUSAND, 8, RoundingMode.HALF_EVEN))
                : BigDecimal.ZERO;
        BigDecimal gst = round(brok.multiply(gstOnBrokerageRate));
        BigDecimal bidAsk = round(settlementAmount.multiply(bidAskHalfSpreadBps).divide(TEN_THOUSAND, 8, RoundingMode.HALF_EVEN));
        BigDecimal slip = round(settlementAmount.multiply(slippageBps).divide(TEN_THOUSAND, 8, RoundingMode.HALF_EVEN));
        BigDecimal total = brok.add(exch).add(stamp).add(gst).add(bidAsk).add(slip);
        return new CostBreakdown(brok, exch, stamp, gst, bidAsk, slip, total);
    }

    private static BigDecimal nonNeg(BigDecimal v) {
        if (v == null) return BigDecimal.ZERO;
        if (v.signum() < 0) throw new IllegalArgumentException("Cost parameter cannot be negative: " + v);
        return v;
    }

    private static BigDecimal round(BigDecimal v) {
        return v.setScale(4, RoundingMode.HALF_EVEN);
    }
}
