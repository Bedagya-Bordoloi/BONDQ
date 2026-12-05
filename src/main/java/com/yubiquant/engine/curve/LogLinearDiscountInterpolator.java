package com.yubiquant.engine.curve;

/** Linear interpolation of ln DF(t) = -z t, i.e. piecewise-flat instantaneous forwards. */
public final class LogLinearDiscountInterpolator implements Interpolator {
    @Override
    public double zeroRate(double[] times, double[] zeros, double t) {
        if (times.length == 1) {
            return zeros[0];
        }
        int i = Interpolator.segment(times, t);
        double l0 = -zeros[i] * times[i];
        double l1 = -zeros[i + 1] * times[i + 1];
        double w = (t - times[i]) / (times[i + 1] - times[i]);
        double lnDf = l0 + w * (l1 - l0);
        return -lnDf / t;
    }
}
