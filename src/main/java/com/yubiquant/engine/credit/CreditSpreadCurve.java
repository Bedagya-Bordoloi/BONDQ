package com.yubiquant.engine.credit;

import com.yubiquant.engine.marketdata.DataQualityStatus;

import java.time.Instant;
import java.util.List;

/**
 * Term structure of credit spreads (in basis points) with full provenance.
 */
public record CreditSpreadCurve(
        String curveId,
        String issuerId,
        String sector,
        CreditRating rating,
        String source,
        Instant observationTimestamp,
        Instant effectiveTimestamp,
        DataQualityStatus qualityStatus,
        List<SpreadNode> nodes
) {
    public record SpreadNode(double tenorYears, double spreadBps) {
        public SpreadNode {
            if (tenorYears <= 0 || !Double.isFinite(tenorYears)) {
                throw new IllegalArgumentException("tenorYears must be positive");
            }
            if (spreadBps < 0 || !Double.isFinite(spreadBps)) {
                throw new IllegalArgumentException("spreadBps must be non-negative");
            }
        }
    }

    public CreditSpreadCurve {
        nodes = nodes == null ? List.of() : nodes.stream()
                .sorted(java.util.Comparator.comparingDouble(SpreadNode::tenorYears))
                .toList();
        if (nodes.isEmpty()) {
            throw new IllegalArgumentException("At least one spread node is required");
        }
    }

    public static CreditSpreadCurve flat(String curveId, String issuerId, String sector, CreditRating rating,
                                         double spreadBps, String source, DataQualityStatus status) {
        Instant now = Instant.now();
        return new CreditSpreadCurve(curveId, issuerId, sector, rating, source, now, now, status,
                List.of(new SpreadNode(1.0, spreadBps), new SpreadNode(10.0, spreadBps)));
    }

    /** Linearly interpolated spread in basis points (flat at ends). */
    public double spreadBpsAt(double tYears) {
        if (tYears <= nodes.get(0).tenorYears()) {
            return nodes.get(0).spreadBps();
        }
        int last = nodes.size() - 1;
        if (tYears >= nodes.get(last).tenorYears()) {
            return nodes.get(last).spreadBps();
        }
        for (int i = 0; i < last; i++) {
            SpreadNode a = nodes.get(i);
            SpreadNode b = nodes.get(i + 1);
            if (tYears >= a.tenorYears() && tYears <= b.tenorYears()) {
                double w = (tYears - a.tenorYears()) / (b.tenorYears() - a.tenorYears());
                return a.spreadBps() + w * (b.spreadBps() - a.spreadBps());
            }
        }
        return nodes.get(last).spreadBps();
    }
}
