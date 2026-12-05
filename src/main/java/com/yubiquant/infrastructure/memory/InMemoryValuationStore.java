package com.yubiquant.infrastructure.memory;

import com.yubiquant.application.Valuation;
import com.yubiquant.application.ValuationStore;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Default store. Values are immutable records; putIfAbsent makes appends idempotent and never overwrites. */
@Component
@Profile("!postgres")
public class InMemoryValuationStore implements ValuationStore {
    private final ConcurrentHashMap<UUID, Valuation> byId = new ConcurrentHashMap<>();

    @Override
    public void append(Valuation v) {
        if (byId.putIfAbsent(v.id(), v) != null) {
            throw new IllegalStateException("valuation " + v.id() + " already exists; the store is append-only");
        }
    }

    @Override
    public Optional<Valuation> findById(UUID id) {
        return Optional.ofNullable(byId.get(id));
    }

    @Override
    public long count() {
        return byId.size();
    }

    @Override
    public List<Valuation> latest(int limit) {
        return byId.values().stream().sorted(Comparator.comparing(Valuation::createdAt).reversed()).limit(limit).toList();
    }

    /**
     * TEST-ONLY tamper hook used by the integration test that proves replay detects a modified record.
     * Not part of the {@link ValuationStore} port, so no production code path can reach it.
     */
    public void tamperOutputHashForTest(UUID id, String fakeOutputHash) {
        byId.computeIfPresent(id, (k, v) -> new Valuation(v.id(), v.createdAt(), v.engineVersion(), v.kind(), v.termsHash(),
                v.curveVersionId(), v.settlementDate(), v.inputCanonicalJson(), v.inputHash(), v.outputCanonicalJson(),
                fakeOutputHash, v.traceJson()));
    }
}
