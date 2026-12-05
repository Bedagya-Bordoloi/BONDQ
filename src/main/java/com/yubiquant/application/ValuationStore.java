package com.yubiquant.application;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Append-only port: there is deliberately no update or delete. */
public interface ValuationStore {
    void append(Valuation valuation);

    Optional<Valuation> findById(UUID id);

    long count();

    /** Most recent first, at most {@code limit}. */
    List<Valuation> latest(int limit);
}
