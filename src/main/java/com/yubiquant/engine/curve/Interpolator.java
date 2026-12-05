package com.yubiquant.engine.curve;

/** Zero rate at time t (years) for t within [t_first, t_last] of the pillars. */
public interface Interpolator {
    double zeroRate(double[] times, double[] zeros, double t);

    /** Index i such that times[i] <= t <= times[i+1]; caller guarantees t is inside the range. */
    static int segment(double[] times, double t) {
        int lo = 0;
        int hi = times.length - 1;
        while (hi - lo > 1) {
            int mid = (lo + hi) >>> 1;
            if (times[mid] <= t) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        return lo;
    }
}
