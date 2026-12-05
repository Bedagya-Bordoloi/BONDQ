package com.yubiquant.engine.curve;

/** Linear interpolation of the zero rate in time (the default). */
public final class LinearZeroInterpolator implements Interpolator {
    @Override
    public double zeroRate(double[] times, double[] zeros, double t) {
        if (times.length == 1) {
            return zeros[0];
        }
        int i = Interpolator.segment(times, t);
        double w = (t - times[i]) / (times[i + 1] - times[i]);
        return zeros[i] + w * (zeros[i + 1] - zeros[i]);
    }
}
