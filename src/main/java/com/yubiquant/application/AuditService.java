package com.yubiquant.application;

import com.yubiquant.application.model.Responses.Audited;
import com.yubiquant.engine.EngineInfo;
import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.error.ErrorCode;
import com.yubiquant.engine.instrument.BondTerms;
import com.yubiquant.engine.instrument.TermsHasher;
import com.yubiquant.engine.trace.CalculationTrace;
import org.springframework.stereotype.Service;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.UUID;

/** Writes the append-only audit record for every valuation. */
@Service
public class AuditService {
    private final ValuationStore store;
    private final Canonicaliser canon;
    private final Clock clock;

    public AuditService(ValuationStore store, Canonicaliser canon) {
        this.store = store;
        this.canon = canon;
        this.clock = Clock.systemUTC();
    }

    /** {@code output} must carry a null valuationId; the returned copy carries the new id. */
    public <T extends Audited<T>> T record(ValuationKind kind, Object input, BondTerms terms, String curveVersionId,
                                           LocalDate settlement, T output, CalculationTrace trace) {
        String inputJson = canon.canonical(input);
        String outputJson = canon.canonical(output);
        UUID id = UUID.randomUUID();
        Valuation v = new Valuation(id, Instant.now(clock), EngineInfo.ENGINE_VERSION, kind, TermsHasher.hash(terms),
                curveVersionId, settlement, inputJson, canon.hash(inputJson), outputJson, canon.hash(outputJson),
                canon.canonical(trace.steps()));
        store.append(v);
        return output.withValuationId(id);
    }

    public Valuation get(UUID id) {
        return store.findById(id).orElseThrow(() -> new EngineException(ErrorCode.NOT_FOUND, "valuation " + id + " not found"));
    }

    public long count() {
        return store.count();
    }
}
