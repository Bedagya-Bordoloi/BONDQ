package com.yubiquant.application;

import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/**
 * Append-only audit record. {@code outputHash} = SHA-256(outputCanonicalJson); replay recomputes the output
 * from {@code inputCanonicalJson} and compares hashes byte for byte. Hashes chain the engine version in via
 * the canonical output, which always carries {@code engineVersion}.
 */
public record Valuation(
        UUID id,
        Instant createdAt,
        String engineVersion,
        ValuationKind kind,
        String termsHash,
        String curveVersionId,
        LocalDate settlementDate,
        String inputCanonicalJson,
        String inputHash,
        String outputCanonicalJson,
        String outputHash,
        String traceJson) {
}
