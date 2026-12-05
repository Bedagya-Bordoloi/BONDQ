package com.yubiquant.application;

import com.yubiquant.engine.curve.CurveSnapshot;

import java.util.Optional;

/** Immutable snapshots keyed by content-derived versionId. */
public interface CurveStore {
    /** Stores the snapshot unless one with the same versionId exists; returns the stored one. */
    CurveSnapshot saveIfAbsent(CurveSnapshot snapshot);

    Optional<CurveSnapshot> find(String versionId);
}
