package com.yubiquant.engine.pricing;

import java.math.BigDecimal;

/** Prices per 100 face, rounded once to the policy scale; I1 holds exactly: dirty == clean + accrued. */
public record PriceResult(BigDecimal dirty, BigDecimal clean, BigDecimal accrued, double dirtyUnrounded) {
}
