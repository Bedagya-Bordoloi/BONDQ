package com.yubiquant.application.dashboard;

import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/** Read model for the web dashboard. Plain records: serialisable by Jackson and by the dev server's writer. */
public record DashboardView(
        LocalDate asOf,
        String currency,
        String engineVersion,
        Kpis kpis,
        List<SeriesPoint> performance,
        List<Slice> allocationByType,
        List<Slice> allocationByMaturity,
        List<CurveQuote> marketWatch,
        List<HoldingView> holdings,
        List<EventView> events,
        List<RecentValuation> recentValuations,
        List<String> warnings) {

    public record Kpis(double marketValue, double marketValueChangePct, double accruedInterest, double accruedChangePct,
                       double dv01, double dv01ChangePct, double weightedYield, double weightedYieldChangeBp,
                       double modifiedDuration, int holdings) {}

    public record SeriesPoint(LocalDate date, double value) {}

    public record Slice(String label, double value, double weight) {}

    public record CurveQuote(String tenor, int tenorDays, double rate, double changeBp, List<Double> spark) {}

    public record HoldingView(String id, String name, String issuer, String type, double coupon, LocalDate maturity,
                              double notional, double yield, double cleanPrice, double dirtyPrice, double marketValue,
                              double weight, double modifiedDuration, double dv01) {}

    public record EventView(LocalDate date, String bondId, String bondName, String kind, double amount) {}

    public record RecentValuation(UUID id, String kind, String bondId, Instant createdAt, String outputHash) {}
}
