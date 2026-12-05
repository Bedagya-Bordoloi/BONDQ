package com.yubiquant.engine.marketdata;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;

/**
 * Deterministic source-selection priority policy:
 * LIVE (1) > DELAYED (2) > EOD (3) > STALE (4) > FALLBACK (5) > UNAVAILABLE (6).
 * Never selects a lower-quality observation merely because it was ingested more recently.
 */
public final class SourceSelectionPolicy {

    public record SelectionDecision(
            CanonicalMarketObservation selected,
            String explanation
    ) {}

    private SourceSelectionPolicy() {}

    public static int priorityRank(DataQualityStatus status) {
        if (status == null) return 99;
        return switch (status) {
            case LIVE -> 1;
            case DELAYED -> 2;
            case EOD -> 3;
            case STALE -> 4;
            case FALLBACK -> 5;
            case REJECTED -> 98;
            case UNAVAILABLE -> 99;
        };
    }

    public static Optional<SelectionDecision> selectBest(List<CanonicalMarketObservation> candidates) {
        if (candidates == null || candidates.isEmpty()) {
            return Optional.empty();
        }
        return candidates.stream()
                .filter(c -> c.qualityStatus() != DataQualityStatus.REJECTED
                        && c.qualityStatus() != DataQualityStatus.UNAVAILABLE)
                .min(Comparator
                        .comparingInt((CanonicalMarketObservation c) -> priorityRank(c.qualityStatus()))
                        .thenComparing(CanonicalMarketObservation::marketTimestamp,
                                Comparator.nullsLast(Comparator.reverseOrder())))
                .map(best -> new SelectionDecision(
                        best,
                        "Selected " + best.qualityStatus() + " from provider " + best.providerId()
                                + " (marketDate=" + best.marketDate() + ", reason=" + best.statusReason() + ")"));
    }
}
