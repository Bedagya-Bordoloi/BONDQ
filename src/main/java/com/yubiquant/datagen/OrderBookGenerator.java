package com.yubiquant.datagen;

import com.yubiquant.engine.demand.DemandRow;
import com.yubiquant.engine.validation.InvariantChecks;

import java.util.ArrayList;
import java.util.List;
import java.util.SplittableRandom;

/**
 * Order books with a known true elasticity: Q = Q0 (P/P0)^(-e*) * exp(N(0, sigma)), e* in [0.5, 5],
 * 20 to 200 rows, P uniform in [80, 120], P0 = 100. (A +/-10% band left low-elasticity books with too little
 * signal for the R^2 >= 0.6 gate; see docs/decisions.md D-011.)
 */
public final class OrderBookGenerator {
    public static final double P0 = 100.0;
    private final SplittableRandom r;
    private final double sigma;

    public OrderBookGenerator(long seed, double sigma) {
        this.r = new SplittableRandom(seed);
        this.sigma = sigma;
    }

    public InvariantChecks.DemandSample next() {
        double e = 0.5 + 4.5 * r.nextDouble();
        int n = 20 + r.nextInt(181);
        double q0 = 1_000 + 9_000 * r.nextDouble();
        List<DemandRow> rows = new ArrayList<>(n);
        for (int i = 0; i < n; i++) {
            double p = 80 + 40 * r.nextDouble();
            double q = q0 * Math.pow(p / P0, -e) * Math.exp(sigma * gaussian());
            rows.add(new DemandRow(p, q));
        }
        return new InvariantChecks.DemandSample(List.copyOf(rows), e);
    }

    public List<InvariantChecks.DemandSample> generate(int count) {
        List<InvariantChecks.DemandSample> out = new ArrayList<>(count);
        for (int i = 0; i < count; i++) out.add(next());
        return out;
    }

    /** Box-Muller; deterministic for a given seed. */
    private double gaussian() {
        double u1 = 1.0 - r.nextDouble();
        double u2 = r.nextDouble();
        return Math.sqrt(-2.0 * Math.log(u1)) * Math.cos(2 * Math.PI * u2);
    }
}
