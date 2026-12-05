package com.yubiquant.engine.pricing;

import com.yubiquant.TestSupport;
import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.validation.ValuationCase;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.math.MathContext;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * Stated bound: |double discounting - high-precision recomputation| < 1e-9 per 100 face. The reference splits the
 * exponent f*t into an integer part (exact BigDecimal power at DECIMAL128) and a fractional part in [0,1).
 */
class ErrorBoundTest {
    @Test
    void doubleDiscountingWithinBoundOn100Bonds() {
        MathContext mc = MathContext.DECIMAL128;
        int n = 0;
        double worst = 0;
        for (ValuationCase c : TestSupport.cases(99, 200)) {
            if (n == 100) break;
            PricingContext ctx;
            try {
                ctx = TestSupport.checks().context(c);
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
                BigDecimal df = BigDecimal.ONE.divide(base.pow(k, mc), mc).multiply(new BigDecimal(Math.pow(baseD, -(e - k))), mc);
                sum = sum.add(new BigDecimal(ctx.amount(i)).multiply(df, mc), mc);
            }
            worst = Math.max(worst, Math.abs(PriceFromYield.dirty(ctx, c.yield(), Compounding.PERIODIC) - sum.doubleValue()));
        }
        assertThat(n).isEqualTo(100);
        assertThat(worst).isLessThan(1e-9);
    }
}
