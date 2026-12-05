package com.yubiquant.engine.daycount;

/** Supported conventions; each maps to one stateless implementation. */
public enum DayCountConvention {
    ACT_360(new Act360()),
    ACT_365F(new Act365Fixed()),
    THIRTY_360_US(new Thirty360US()),
    THIRTY_E_360(new Thirty360E()),
    ACT_ACT_ISDA(new ActActIsda()),
    ACT_ACT_ICMA(new ActActIcma());

    private final DayCount impl;

    DayCountConvention(DayCount impl) {
        this.impl = impl;
    }

    public DayCount impl() {
        return impl;
    }
}
