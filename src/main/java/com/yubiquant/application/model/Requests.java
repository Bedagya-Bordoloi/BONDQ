package com.yubiquant.application.model;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.yubiquant.engine.curve.CurvePoint;
import com.yubiquant.engine.curve.InterpolationMethod;
import com.yubiquant.engine.demand.DemandRow;
import com.yubiquant.engine.demand.ElasticityFit;
import com.yubiquant.engine.instrument.BondTerms;
import com.yubiquant.engine.pricing.Compounding;
import jakarta.validation.Valid;
import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.List;

/**
 * Request bodies. Bean Validation checks structure (presence, positivity of sizes); every financial rule
 * (frequencies, date order, stubs...) is enforced by the engine and surfaces as a typed ErrorCode.
 */
public final class Requests {
    private Requests() {}

    public record CashflowRequest(@NotNull BondTerms terms) {}

    public record PriceRequest(@NotNull BondTerms terms, @NotNull LocalDate settlementDate, @NotNull Double yield,
                               Compounding compounding) {
        public Compounding effectiveCompounding() {
            return compounding == null ? Compounding.PERIODIC : compounding;
        }
    }

    public record YieldRequest(@NotNull BondTerms terms, @NotNull LocalDate settlementDate, BigDecimal cleanPrice,
                               BigDecimal dirtyPrice, Compounding compounding) {
        @JsonIgnore
        @AssertTrue(message = "exactly one of cleanPrice or dirtyPrice is required")
        public boolean isExactlyOnePrice() {
            return (cleanPrice == null) != (dirtyPrice == null);
        }

        public Compounding effectiveCompounding() {
            return compounding == null ? Compounding.PERIODIC : compounding;
        }
    }

    public record RiskRequest(@NotNull BondTerms terms, @NotNull LocalDate settlementDate, @NotNull Double yield,
                              Compounding compounding, @Positive BigDecimal notional) {
        public Compounding effectiveCompounding() {
            return compounding == null ? Compounding.PERIODIC : compounding;
        }
    }

    /**
     * @param compounding optional; if supplied it must equal the snapshot's compounding (invariant I12)
     */
    public record CurvePriceRequest(@NotNull BondTerms terms, @NotNull LocalDate settlementDate, @NotBlank String curveVersionId,
                                    BigDecimal marketDirtyPrice, Compounding compounding, InterpolationMethod interpolation,
                                    boolean allowFlatExtrapolation) {}

    public record BatchPriceRequest(@NotNull @NotEmpty List<@Valid @NotNull PriceRequest> items) {}

    public record CurveUploadRequest(@NotNull LocalDate asOf, String source, @NotNull @NotEmpty List<@NotNull CurvePoint> points,
                                     Compounding compounding) {}

    public record DemandFitRequest(@NotNull List<@NotNull DemandRow> rows, Double minRSquared) {}

    /**
     * @param templateTerms optional FIXED bond used to convert the clearing price to a yield and an implied par coupon
     */
    public record DemandClearRequest(@NotNull ElasticityFit fit, @NotNull @Positive Double supply, @Positive Double minSize,
                                     BondTerms templateTerms, LocalDate settlementDate, Compounding compounding) {}
}
