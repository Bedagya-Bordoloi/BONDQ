package com.yubiquant.engine.credit;

import com.yubiquant.engine.calendar.WeekendOnlyCalendar;
import com.yubiquant.engine.daycount.DayCountConvention;
import com.yubiquant.engine.instrument.BondTerms;
import com.yubiquant.engine.instrument.InstrumentMaster;
import com.yubiquant.engine.marketdata.DataProvenance;
import com.yubiquant.engine.marketdata.DataQualityStatus;
import com.yubiquant.engine.marketdata.MarketDataValidator;
import com.yubiquant.engine.marketdata.MarketQuote;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.List;

import static org.assertj.core.api.Assertions.assertThat;

class CreditAndMarketDataTest {

    @Test
    void hazardCurveEnforcesSurvivalProbabilityBoundsAndMonotonicity() {
        CreditSpreadCurve curve = CreditSpreadCurve.flat(
                "CRV-AA", "ISS-1", "FINANCIAL", CreditRating.AA, 140.0, "TEST", DataQualityStatus.FALLBACK);
        HazardCurve hazard = HazardCurve.fromSpreadCurve(curve, 0.40);

        double s0 = hazard.survivalProbability(0.0);
        double s1 = hazard.survivalProbability(1.0);
        double s5 = hazard.survivalProbability(5.0);
        double s10 = hazard.survivalProbability(10.0);

        assertThat(s0).isEqualTo(1.0);
        assertThat(s1).isBetween(0.0, 1.0);
        assertThat(s5).isBetween(0.0, s1);
        assertThat(s10).isBetween(0.0, s5);
        assertThat(hazard.marginalDefaultProbability(1.0, 5.0)).isEqualTo(s1 - s5);
    }

    @Test
    void creditRiskCalculatorReconcilesEcl() {
        BondTerms terms = BondTerms.fixed("INE134E08LL2", 0.0815, 2,
                LocalDate.of(2024, 6, 15), LocalDate.of(2029, 6, 15), DayCountConvention.ACT_365F);
        InstrumentMaster bond = new InstrumentMaster(
                "INE134E08LL2", "INE134E08LL2", "8.15% PFC 2029",
                "PFC", "Power Finance Corp", InstrumentMaster.IssuerType.PSU,
                "POWER", "INR", BigDecimal.valueOf(100),
                InstrumentMaster.TaxClassification.TAXABLE, "AA+",
                InstrumentMaster.Seniority.SENIOR_SECURED, InstrumentMaster.ListingStatus.LISTED,
                BigDecimal.valueOf(100000), BigDecimal.valueOf(100000),
                InstrumentMaster.LiquidityTier.HIGH, terms,
                List.of(), List.of(), List.of());

        CreditSpreadCurve spreadCurve = CreditSpreadCurve.flat(
                "PFC-AA+", "PFC", "POWER", CreditRating.AA_PLUS, 110.0, "TEST", DataQualityStatus.FALLBACK);

        CreditRiskCalculator.BondCreditAnalysis res = CreditRiskCalculator.analyze(
                bond, LocalDate.of(2026, 6, 15), 0.070, spreadCurve, 0.45,
                new BigDecimal("1000000"), WeekendOnlyCalendar.INSTANCE);

        assertThat(res.survivalProbabilityToMaturity()).isBetween(0.0, 1.0);
        assertThat(res.expectedCreditLoss().signum()).isPositive();
        assertThat(res.cs01Per100Face().signum()).isPositive();
        assertThat(res.spreadDuration().signum()).isPositive();

        BigDecimal expectedEcl = res.exposureAtDefault()
                .multiply(BigDecimal.valueOf(res.cumulativeDefaultProbability()))
                .multiply(BigDecimal.valueOf(res.lossGivenDefault()))
                .setScale(4, java.math.RoundingMode.HALF_EVEN);
        assertThat(res.expectedCreditLoss()).isEqualByComparingTo(expectedEcl);
    }

    @Test
    void portfolioCreditAnalyzerComputesConcentrationAndVar() {
        var positions = List.of(
                new PortfolioCreditRiskAnalyzer.PositionCreditInput("B1", "ISS1", "POWER", CreditRating.AAA, new BigDecimal("500000"), 150.0, 0.02, 0.55),
                new PortfolioCreditRiskAnalyzer.PositionCreditInput("B2", "ISS2", "NBFC", CreditRating.AA, new BigDecimal("500000"), 200.0, 0.05, 0.55)
        );
        var report = PortfolioCreditRiskAnalyzer.analyze(positions, 0.20, 2000, 42L);
        assertThat(report.totalMarketValue()).isEqualByComparingTo("1000000.0000");
        assertThat(report.issuerHhi()).isCloseTo(0.50, org.assertj.core.data.Offset.offset(1e-4));
        assertThat(report.creditExpectedShortfall99()).isGreaterThanOrEqualTo(report.creditVar99());
    }

    @Test
    void marketDataValidatorDetectsStaleAndOutOfBoundsQuotes() {
        Instant now = Instant.now();
        DataProvenance oldProv = new DataProvenance(
                "SRC", "TEST_LIVE", "B1", "QUOTE", now, now.minus(2, ChronoUnit.HOURS),
                1L, "abc", DataQualityStatus.LIVE, "INR", "PRICE", List.of(), "1.0.0");
        MarketQuote staleQuote = new MarketQuote("B1", new BigDecimal("100.5"), null, new BigDecimal("0.07"),
                BigDecimal.ZERO, "SOV", oldProv);
        MarketQuote validatedStale = MarketDataValidator.validate(staleQuote, null, now, MarketDataValidator.Policy.defaults());
        assertThat(validatedStale.provenance().qualityStatus()).isEqualTo(DataQualityStatus.STALE);

        DataProvenance freshProv = new DataProvenance(
                "SRC", "TEST_LIVE", "B1", "QUOTE", now, now,
                2L, "def", DataQualityStatus.LIVE, "INR", "PRICE", List.of(), "1.0.0");
        MarketQuote badQuote = new MarketQuote("B1", new BigDecimal("999.0"), null, new BigDecimal("0.07"),
                BigDecimal.ZERO, "SOV", freshProv);
        MarketQuote validatedBad = MarketDataValidator.validate(badQuote, null, now, MarketDataValidator.Policy.defaults());
        assertThat(validatedBad.provenance().qualityStatus()).isEqualTo(DataQualityStatus.REJECTED);
    }
}
