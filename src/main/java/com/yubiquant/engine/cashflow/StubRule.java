package com.yubiquant.engine.cashflow;

/** Classification of an accrual period relative to the regular coupon grid. */
public enum StubRule {
    REGULAR,
    SHORT_FIRST,
    LONG_FIRST,
    SHORT_LAST,
    LONG_LAST;

    public boolean isStub() {
        return this != REGULAR;
    }
}
