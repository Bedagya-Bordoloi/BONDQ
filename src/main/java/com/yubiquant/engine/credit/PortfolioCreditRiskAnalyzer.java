package com.yubiquant.engine.credit;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

/**
 * Portfolio-level credit risk analytics:
 * issuer/sector/rating concentration (HHI & max single-name share),
 * total ECL, portfolio CS01, and parametric one-factor Gaussian copula
 * Credit VaR & Expected Shortfall (clearly labelled with correlation assumption).
 */
public final class PortfolioCreditRiskAnalyzer {

    private PortfolioCreditRiskAnalyzer() {}

    public record PositionCreditInput(
            String instrumentId,
            String issuerId,
            String sector,
            CreditRating rating,
            BigDecimal marketValue,
            double cs01Total,
            double cumulativePd,
            double lgd
    ) {}

    public record PortfolioCreditReport(
            BigDecimal totalMarketValue,
            BigDecimal totalExpectedCreditLoss,
            BigDecimal totalCs01,
            double issuerHhi,
            double maxIssuerConcentrationPct,
            double sectorHhi,
            Map<String, BigDecimal> ratingDistributionPct,
            Map<String, BigDecimal> sectorDistributionPct,
            BigDecimal creditVar99,
            BigDecimal creditExpectedShortfall99,
            double assumedAssetCorrelation,
            String methodologyDisclosure
    ) {}

    public static PortfolioCreditReport analyze(
            List<PositionCreditInput> positions,
            double assumedAssetCorrelation,
            int monteCarloPaths,
            long seed) {

        if (positions == null || positions.isEmpty()) {
            return new PortfolioCreditReport(
                    BigDecimal.ZERO, BigDecimal.ZERO, BigDecimal.ZERO,
                    0.0, 0.0, 0.0, Map.of(), Map.of(),
                    BigDecimal.ZERO, BigDecimal.ZERO, assumedAssetCorrelation,
                    "Empty portfolio.");
        }

        BigDecimal totalMv = BigDecimal.ZERO;
        BigDecimal totalEcl = BigDecimal.ZERO;
        double totalCs01 = 0.0;
        Map<String, BigDecimal> byIssuer = new LinkedHashMap<>();
        Map<String, BigDecimal> bySector = new LinkedHashMap<>();
        Map<String, BigDecimal> byRating = new LinkedHashMap<>();

        for (PositionCreditInput p : positions) {
            totalMv = totalMv.add(p.marketValue());
            BigDecimal ecl = p.marketValue()
                    .multiply(BigDecimal.valueOf(p.cumulativePd()))
                    .multiply(BigDecimal.valueOf(p.lgd()));
            totalEcl = totalEcl.add(ecl);
            totalCs01 += p.cs01Total();

            String iss = p.issuerId() == null ? "UNKNOWN" : p.issuerId();
            String sec = p.sector() == null ? "UNCLASSIFIED" : p.sector();
            String rat = p.rating() == null ? "UNRATED" : p.rating().label();

            byIssuer.merge(iss, p.marketValue(), BigDecimal::add);
            bySector.merge(sec, p.marketValue(), BigDecimal::add);
            byRating.merge(rat, p.marketValue(), BigDecimal::add);
        }

        double mvDouble = totalMv.doubleValue();
        double issuerHhi = 0.0;
        double maxIssuerPct = 0.0;
        for (BigDecimal v : byIssuer.values()) {
            double share = mvDouble > 0 ? v.doubleValue() / mvDouble : 0.0;
            issuerHhi += share * share;
            maxIssuerPct = Math.max(maxIssuerPct, share * 100.0);
        }

        double sectorHhi = 0.0;
        Map<String, BigDecimal> sectorPct = new LinkedHashMap<>();
        for (var e : bySector.entrySet()) {
            double share = mvDouble > 0 ? e.getValue().doubleValue() / mvDouble : 0.0;
            sectorHhi += share * share;
            sectorPct.put(e.getKey(), BigDecimal.valueOf(share * 100.0).setScale(2, RoundingMode.HALF_EVEN));
        }

        Map<String, BigDecimal> ratingPct = new LinkedHashMap<>();
        for (var e : byRating.entrySet()) {
            double share = mvDouble > 0 ? e.getValue().doubleValue() / mvDouble : 0.0;
            ratingPct.put(e.getKey(), BigDecimal.valueOf(share * 100.0).setScale(2, RoundingMode.HALF_EVEN));
        }

        // One-factor Gaussian copula Monte Carlo for Credit VaR (99%) and ES (99%)
        double rho = Math.max(0.0, Math.min(0.99, assumedAssetCorrelation));
        double sqrtRho = Math.sqrt(rho);
        double sqrtOneMinusRho = Math.sqrt(1.0 - rho);
        int paths = Math.max(1000, monteCarloPaths);

        double[] thresholds = new double[positions.size()];
        double[] lgdMv = new double[positions.size()];
        for (int i = 0; i < positions.size(); i++) {
            double pd = Math.max(1e-7, Math.min(0.999999, positions.get(i).cumulativePd()));
            thresholds[i] = inverseNormalCdf(pd);
            lgdMv[i] = positions.get(i).marketValue().doubleValue() * positions.get(i).lgd();
        }

        Random rng = new Random(seed);
        double[] losses = new double[paths];
        for (int m = 0; m < paths; m++) {
            double zSys = rng.nextGaussian();
            double pathLoss = 0.0;
            for (int i = 0; i < positions.size(); i++) {
                double eps = rng.nextGaussian();
                double asset = sqrtRho * zSys + sqrtOneMinusRho * eps;
                if (asset < thresholds[i]) {
                    pathLoss += lgdMv[i];
                }
            }
            losses[m] = pathLoss;
        }
        Arrays.sort(losses);
        int varIdx = Math.min(paths - 1, (int) Math.floor(0.99 * paths));
        double var99 = losses[varIdx];
        double tailSum = 0.0;
        int tailCount = 0;
        for (int i = varIdx; i < paths; i++) {
            tailSum += losses[i];
            tailCount++;
        }
        double es99 = tailCount > 0 ? tailSum / tailCount : var99;

        return new PortfolioCreditReport(
                totalMv.setScale(4, RoundingMode.HALF_EVEN),
                totalEcl.setScale(4, RoundingMode.HALF_EVEN),
                BigDecimal.valueOf(totalCs01).setScale(4, RoundingMode.HALF_EVEN),
                Math.round(issuerHhi * 10000.0) / 10000.0,
                Math.round(maxIssuerPct * 100.0) / 100.0,
                Math.round(sectorHhi * 10000.0) / 10000.0,
                ratingPct,
                sectorPct,
                BigDecimal.valueOf(var99).setScale(4, RoundingMode.HALF_EVEN),
                BigDecimal.valueOf(es99).setScale(4, RoundingMode.HALF_EVEN),
                rho,
                "One-factor Gaussian copula (" + paths + " deterministic paths, seed=" + seed +
                        ") with configurable parametric asset correlation rho=" + rho +
                        " (not statistically calibrated from historical default time series)."
        );
    }

    /** Acklam's rational approximation for inverse standard normal CDF. */
    private static double inverseNormalCdf(double p) {
        double a1 = -3.969683028665376e+01, a2 = 2.209460984245205e+02, a3 = -2.759285104469687e+02;
        double a4 = 1.383577518672690e+02, a5 = -3.066479806614716e+01, a6 = 2.506628277459239e+00;
        double b1 = -5.447609879822406e+01, b2 = 1.615858368580409e+02, b3 = -1.556989798598866e+02;
        double b4 = 6.680131188771972e+01, b5 = -1.328068155288572e+01;
        double c1 = -7.784894002430293e-03, c2 = -3.223964580411365e-01, c3 = -2.400758277161838e+00;
        double c4 = -2.549732539343734e+00, c5 = 4.374664141464968e+00, c6 = 2.938163982698783e+00;
        double d1 = 7.784695709041462e-03, d2 = 3.224671290700398e-01, d3 = 2.445134137142996e+00, d4 = 3.754408661907416e+00;
        double pLow = 0.02425, pHigh = 1 - pLow;
        if (p < pLow) {
            double q = Math.sqrt(-2 * Math.log(p));
            return (((((c1 * q + c2) * q + c3) * q + c4) * q + c5) * q + c6) / ((((d1 * q + d2) * q + d3) * q + d4) * q + 1);
        } else if (p <= pHigh) {
            double q = p - 0.5, r = q * q;
            return (((((a1 * r + a2) * r + a3) * r + a4) * r + a5) * r + a6) * q / (((((b1 * r + b2) * r + b3) * r + b4) * r + b5) * r + 1);
        } else {
            double q = Math.sqrt(-2 * Math.log(1 - p));
            return -(((((c1 * q + c2) * q + c3) * q + c4) * q + c5) * q + c6) / ((((d1 * q + d2) * q + d3) * q + d4) * q + 1);
        }
    }
}
