package com.yubiquant.infrastructure.memory;

import com.yubiquant.application.CurveStore;
import com.yubiquant.engine.curve.CurveSnapshot;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;

import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Component
@Profile("!postgres")
public class InMemoryCurveStore implements CurveStore {
    private final ConcurrentHashMap<String, CurveSnapshot> byVersion = new ConcurrentHashMap<>();

    @Override
    public CurveSnapshot saveIfAbsent(CurveSnapshot snapshot) {
        CurveSnapshot prev = byVersion.putIfAbsent(snapshot.versionId(), snapshot);
        return prev == null ? snapshot : prev;
    }

    @Override
    public Optional<CurveSnapshot> find(String versionId) {
        return Optional.ofNullable(byVersion.get(versionId));
    }
}
