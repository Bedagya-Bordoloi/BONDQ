package com.yubiquant.engine.curve;

public enum InterpolationMethod {
    LINEAR_ZERO(new LinearZeroInterpolator()),
    LOG_LINEAR_DISCOUNT(new LogLinearDiscountInterpolator());

    private final Interpolator impl;

    InterpolationMethod(Interpolator impl) {
        this.impl = impl;
    }

    public Interpolator impl() {
        return impl;
    }
}
