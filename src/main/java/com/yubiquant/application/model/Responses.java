package com.yubiquant.application.model;

import com.fasterxml.jackson.databind.JsonNode;
import com.yubiquant.application.ValuationKind;
import com.yubiquant.engine.cashflow.CashFlowType;
import com.yubiquant.engine.cashflow.StubRule;
import com.yubiquant.engine.curve.CurvePoint;
import com.yubiquant.engine.curve.CurveStatus;
import com.yubiquant.engine.pricing.Compounding;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.UUID;

/**
 * Response bodies. Every number is a BigDecimal already rounded to its policy scale, so the canonical JSON
 * (and therefore every hash) is fixed. Audited responses are first built with a null valuationId, hashed,
 * then stamped with the id via {@link Audited#withValuationId}.
 */
public final class Responses {
    private Responses() {}

    public interface Audited<T> {
        UUID valuationId();

        T withValuationId(UUID id);
    }

    public record CashFlowView(LocalDate accrualStart, LocalDate accrualEnd, LocalDate paymentDate, BigDecimal yearFraction,
                               BigDecimal rate, BigDecimal couponAmount, BigDecimal principalAmount, BigDecimal amount,
                               CashFlowType type, boolean isStub, StubRule stubRule) {}

    public record CashflowResponse(String bondId, String termsHash, String engineVersion, int count, List<CashFlowView> cashFlows) {}

    public record PriceResponse(UUID valuationId, String bondId, BigDecimal dirtyPrice, BigDecimal cleanPrice,
                                BigDecimal accruedInterest, BigDecimal yield, Compounding compounding, String engineVersion)
            implements Audited<PriceResponse> {
        public PriceResponse withValuationId(UUID id) {
            return new PriceResponse(id, bondId, dirtyPrice, cleanPrice, accruedInterest, yield, compounding, engineVersion);
        }
    }

    public record YieldResponse(UUID valuationId, String bondId, BigDecimal yield, int iterations, BigDecimal targetDirtyPrice,
                                BigDecimal accruedInterest, Compounding compounding, String engineVersion)
            implements Audited<YieldResponse> {
        public YieldResponse withValuationId(UUID id) {
            return new YieldResponse(id, bondId, yield, iterations, targetDirtyPrice, accruedInterest, compounding, engineVersion);
        }
    }

    public record ShockRow(int shockBp, BigDecimal fullRepricePrice, BigDecimal durationConvexityEstimate, BigDecimal error) {}

    public record RiskResponse(UUID valuationId, String bondId, BigDecimal yield, BigDecimal dirtyPrice,
                               BigDecimal macaulayDuration, BigDecimal modifiedDuration, BigDecimal convexity,
                               BigDecimal dv01, BigDecimal dv01Notional, BigDecimal dv01FiniteDifference,
                               BigDecimal yieldElasticityOfPrice, List<ShockRow> shockTable, Compounding compounding,
                               String engineVersion) implements Audited<RiskResponse> {
        public RiskResponse withValuationId(UUID id) {
            return new RiskResponse(id, bondId, yield, dirtyPrice, macaulayDuration, modifiedDuration, convexity, dv01,
                    dv01Notional, dv01FiniteDifference, yieldElasticityOfPrice, shockTable, compounding, engineVersion);
        }
    }

    public record CurvePriceResponse(UUID valuationId, String bondId, String curveVersionId, BigDecimal dirtyPrice,
                                     BigDecimal cleanPrice, BigDecimal accruedInterest, BigDecimal zSpread,
                                     Integer zSpreadIterations, boolean extrapolated, String engineVersion)
            implements Audited<CurvePriceResponse> {
        public CurvePriceResponse withValuationId(UUID id) {
            return new CurvePriceResponse(id, bondId, curveVersionId, dirtyPrice, cleanPrice, accruedInterest, zSpread,
                    zSpreadIterations, extrapolated, engineVersion);
        }
    }

    public record BatchItemResult(int index, String bondId, String status, PriceResponse result, String errorCode, String message) {}

    public record BatchResponse(int count, int succeeded, int failed, long elapsedMillis, int threads, String outputHash,
                                List<BatchItemResult> results) {}

    public record CurveResponse(String versionId, LocalDate asOf, String source, Compounding compounding, String checksum,
                                CurveStatus status, String statusReason, List<CurvePoint> points) {}

    public record FitResponse(BigDecimal elasticity, BigDecimal intercept, BigDecimal rSquared, BigDecimal standardError,
                              int n, BigDecimal arcElasticity) {}

    public record ClearResponse(BigDecimal clearingPrice, BigDecimal quantityAtClearing, BigDecimal proceedsMaxPrice,
                                BigDecimal proceedsMaxQuantity, BigDecimal impliedYield, BigDecimal impliedParCoupon) {}

    public record ValuationView(UUID id, Instant createdAt, String engineVersion, ValuationKind kind, String termsHash,
                                String curveVersionId, LocalDate settlementDate, String inputHash, String outputHash,
                                JsonNode input, JsonNode output, JsonNode trace) {}

    public record ReplayResponse(UUID valuationId, boolean match, String storedOutputHash, String recomputedOutputHash) {}
}
