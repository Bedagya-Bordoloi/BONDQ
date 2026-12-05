package com.yubiquant.application;

import com.yubiquant.application.model.Requests.CurvePriceRequest;
import com.yubiquant.application.model.Requests.PriceRequest;
import com.yubiquant.application.model.Requests.RiskRequest;
import com.yubiquant.application.model.Requests.YieldRequest;
import com.yubiquant.application.model.Responses.ReplayResponse;
import com.yubiquant.engine.EngineInfo;
import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.error.ErrorCode;
import com.yubiquant.engine.trace.CalculationTrace;
import org.springframework.stereotype.Service;

import java.util.UUID;

/** Recomputes a stored valuation from its canonical input and compares output hashes byte for byte (I15). */
@Service
public class ReplayService {
    private final AuditService audit;
    private final ValuationService valuations;
    private final Canonicaliser canon;

    public ReplayService(AuditService audit, ValuationService valuations, Canonicaliser canon) {
        this.audit = audit;
        this.valuations = valuations;
        this.canon = canon;
    }

    public static final class ReplayMismatchException extends EngineException {
        private final transient ReplayResponse response;

        public ReplayMismatchException(ReplayResponse response, String why) {
            super(ErrorCode.REPLAY_MISMATCH, why);
            this.response = response;
        }

        public ReplayResponse response() {
            return response;
        }
    }

    public ReplayResponse replay(UUID id) {
        Valuation v = audit.get(id);
        if (!EngineInfo.ENGINE_VERSION.equals(v.engineVersion())) {
            throw new ReplayMismatchException(new ReplayResponse(id, false, v.outputHash(), null),
                    "stored with engine " + v.engineVersion() + ", running " + EngineInfo.ENGINE_VERSION);
        }
        String in = v.inputCanonicalJson();
        CalculationTrace t = new CalculationTrace();
        Object out = switch (v.kind()) {
            case PRICE -> valuations.computePrice(canon.read(in, PriceRequest.class), t);
            case YIELD -> valuations.computeYield(canon.read(in, YieldRequest.class), t);
            case RISK -> valuations.computeRisk(canon.read(in, RiskRequest.class), t);
            case CURVE_PRICE -> valuations.computeCurvePrice(canon.read(in, CurvePriceRequest.class), t);
        };
        String hash = canon.hash(canon.canonical(out));
        ReplayResponse resp = new ReplayResponse(id, hash.equals(v.outputHash()), v.outputHash(), hash);
        if (!resp.match()) {
            throw new ReplayMismatchException(resp, "recomputed output hash differs from stored hash");
        }
        return resp;
    }
}
