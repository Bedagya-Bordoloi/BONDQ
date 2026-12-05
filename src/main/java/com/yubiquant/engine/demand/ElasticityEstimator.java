package com.yubiquant.engine.demand;

import com.yubiquant.engine.error.EngineException;

import java.util.List;

/**
 * OLS of ln Q on ln P. Slope b = Sxy / Sxx, e = -b, a = mean(lnQ) - b mean(lnP),
 * R^2 = 1 - SSR/SST, SE(e) = sqrt(SSR / (n - 2) / Sxx). Rejected (DEMAND_FIT_REJECTED) when n < 4,
 * any price or quantity is non-positive, all prices are equal, R^2 < minRSquared, or e <= 0.
 */
public final class ElasticityEstimator {
    public static final double DEFAULT_MIN_R_SQUARED = 0.6;

    private ElasticityEstimator() {}

    public static ElasticityFit fit(List<DemandRow> rows, double minRSquared) {
        if (rows == null || rows.size() < 4) {
            throw new EngineException.FitRejectedException("need at least 4 rows, got " + (rows == null ? 0 : rows.size()));
        }
        int n = rows.size();
        double[] x = new double[n];
        double[] y = new double[n];
        double mx = 0;
        double my = 0;
        DemandRow minP = rows.get(0);
        DemandRow maxP = rows.get(0);
        for (int i = 0; i < n; i++) {
            DemandRow r = rows.get(i);
            if (!(r.price() > 0) || !(r.quantity() > 0) || !Double.isFinite(r.price()) || !Double.isFinite(r.quantity())) {
                throw new EngineException.FitRejectedException("row " + i + " has non-positive or non-finite price/quantity");
            }
            x[i] = Math.log(r.price());
            y[i] = Math.log(r.quantity());
            mx += x[i];
            my += y[i];
            if (r.price() < minP.price()) minP = r;
            if (r.price() > maxP.price()) maxP = r;
        }
        mx /= n;
        my /= n;
        double sxx = 0;
        double sxy = 0;
        double sst = 0;
        for (int i = 0; i < n; i++) {
            sxx += (x[i] - mx) * (x[i] - mx);
            sxy += (x[i] - mx) * (y[i] - my);
            sst += (y[i] - my) * (y[i] - my);
        }
        if (sxx <= 0) {
            throw new EngineException.FitRejectedException("all prices are equal; elasticity is not identified");
        }
        double b = sxy / sxx;
        double a = my - b * mx;
        double ssr = 0;
        for (int i = 0; i < n; i++) {
            double res = y[i] - (a + b * x[i]);
            ssr += res * res;
        }
        double r2 = sst > 0 ? 1.0 - ssr / sst : 0.0;
        double se = Math.sqrt(ssr / (n - 2) / sxx);
        double e = -b;
        if (r2 < minRSquared) {
            throw new EngineException.FitRejectedException("R^2 " + r2 + " below minimum " + minRSquared);
        }
        if (e <= 0) {
            throw new EngineException.FitRejectedException("fitted elasticity " + e + " is not positive (demand must slope down)");
        }
        double dq = (maxP.quantity() - minP.quantity()) / ((maxP.quantity() + minP.quantity()) / 2.0);
        double dp = (maxP.price() - minP.price()) / ((maxP.price() + minP.price()) / 2.0);
        double arc = -dq / dp;
        return new ElasticityFit(e, a, r2, se, n, arc);
    }
}
