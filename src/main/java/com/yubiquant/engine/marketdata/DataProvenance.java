package com.yubiquant.engine.marketdata;

import java.time.Instant;
import java.util.List;

/** Complete audit provenance for a market-data observation. */
public record DataProvenance(
        String sourceId,
        String provider,
        String instrumentId,
        String dataType,
        Instant ingestedAt,
        Instant asOfTimestamp,
        long sequenceId,
        String contentHash,
        DataQualityStatus qualityStatus,
        String currency,
        String units,
        List<String> validationIssues,
        String transformationVersion
) {
    public DataProvenance {
        validationIssues = validationIssues == null ? List.of() : List.copyOf(validationIssues);
        transformationVersion = (transformationVersion == null || transformationVersion.isBlank())
                ? "1.0.0" : transformationVersion;
    }

    public DataProvenance withStatus(DataQualityStatus status, List<String> extraIssues) {
        List<String> merged = new java.util.ArrayList<>(validationIssues);
        if (extraIssues != null) {
            merged.addAll(extraIssues);
        }
        return new DataProvenance(
                sourceId, provider, instrumentId, dataType, ingestedAt, asOfTimestamp,
                sequenceId, contentHash, status, currency, units, merged, transformationVersion);
    }
}
