package com.yubiquant.application;

import com.yubiquant.application.model.Requests.CurveUploadRequest;
import com.yubiquant.application.model.Responses.CurveResponse;
import com.yubiquant.engine.curve.CurveSnapshot;
import com.yubiquant.engine.curve.DiscountCurve;
import com.yubiquant.engine.curve.InterpolationMethod;
import com.yubiquant.engine.error.EngineException;
import com.yubiquant.engine.error.ErrorCode;
import org.springframework.stereotype.Service;

/** Curve upload (content-addressed, idempotent) and lookup. */
@Service
public class CurveService {
    private final CurveStore store;

    public CurveService(CurveStore store) {
        this.store = store;
    }

    public CurveResponse upload(CurveUploadRequest r) {
        CurveSnapshot s = CurveSnapshot.create(r.asOf(), r.source(), r.points(), r.compounding());
        return view(store.saveIfAbsent(s));
    }

    public CurveResponse get(String versionId) {
        return view(store.find(versionId).orElseThrow(() -> new EngineException(ErrorCode.NOT_FOUND, "curve " + versionId + " not found")));
    }

    /** I13: unknown or REJECTED snapshots never produce a valuation. */
    public DiscountCurve priceable(String versionId, InterpolationMethod method, boolean allowFlatExtrapolation) {
        CurveSnapshot s = store.find(versionId)
                .orElseThrow(() -> new EngineException.StaleSnapshotException("unknown curve snapshot " + versionId));
        return new DiscountCurve(s, method, allowFlatExtrapolation);
    }

    static CurveResponse view(CurveSnapshot s) {
        return new CurveResponse(s.versionId(), s.asOf(), s.source(), s.compounding(), s.checksum(), s.status(), s.statusReason(), s.points());
    }
}
