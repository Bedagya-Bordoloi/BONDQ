package com.yubiquant.engine.instrument;

/** A validated instrument. Construct only through {@link #of(BondTerms)}. */
public sealed interface Bond permits FixedRateBond, ZeroCouponBond, FloatingRateBond {
    BondTerms terms();

    static Bond of(BondTerms terms) {
        if (terms == null) {
            throw new com.yubiquant.engine.error.EngineException.InvalidTermsException("terms are required");
        }
        terms.validate();
        return switch (terms.type()) {
            case FIXED -> new FixedRateBond(terms);
            case ZERO -> new ZeroCouponBond(terms);
            case FLOATING -> new FloatingRateBond(terms);
        };
    }
}
