package com.yubiquant.engine.validation;

import com.yubiquant.engine.instrument.BondTerms;

import java.time.LocalDate;

/** A bond, a settlement date and a yield: the unit of work for invariant sweeps and batch pricing. */
public record ValuationCase(BondTerms terms, LocalDate settlement, double yield) {
}
