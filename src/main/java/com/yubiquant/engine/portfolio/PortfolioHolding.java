package com.yubiquant.engine.portfolio;

import com.yubiquant.engine.instrument.InstrumentMaster;
import com.yubiquant.engine.marketdata.DataQualityStatus;

import java.math.BigDecimal;

/** A single bond position in a portfolio with its market yield, spread, and provenance status. */
public record PortfolioHolding(
        InstrumentMaster instrument,
        BigDecimal faceValue,
        double marketYield,
        double spreadBps,
        DataQualityStatus dataQuality
) {
    public PortfolioHolding {
        if (instrument == null) throw new IllegalArgumentException("instrument is required");
        if (faceValue == null || faceValue.signum() <= 0) {
            throw new IllegalArgumentException("faceValue must be positive");
        }
        dataQuality = dataQuality == null ? DataQualityStatus.FALLBACK : dataQuality;
    }
}
