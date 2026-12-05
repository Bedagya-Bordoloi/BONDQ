package com.yubiquant.application;

import com.yubiquant.application.marketdata.MarketDataFeedService;
import com.yubiquant.engine.backtest.BacktestEngine;
import com.yubiquant.engine.daycount.DayCountConvention;
import com.yubiquant.engine.instrument.BondTerms;
import com.yubiquant.engine.instrument.InstrumentMaster;
import com.yubiquant.engine.instrument.InstrumentMaster.IssuerType;
import com.yubiquant.engine.instrument.InstrumentMaster.ListingStatus;
import com.yubiquant.engine.instrument.InstrumentMaster.LiquidityTier;
import com.yubiquant.engine.instrument.InstrumentMaster.Seniority;
import com.yubiquant.engine.instrument.InstrumentMaster.TaxClassification;
import com.yubiquant.engine.lifecycle.LifecycleResult;
import com.yubiquant.engine.marketdata.DataQualityStatus;
import com.yubiquant.engine.marketdata.MarketQuote;
import com.yubiquant.engine.portfolio.DecisionIntelligenceEngine;
import com.yubiquant.engine.portfolio.InvestorProfile;
import com.yubiquant.engine.portfolio.OptimizationRequest;
import com.yubiquant.engine.portfolio.OptimizationResult;
import com.yubiquant.engine.portfolio.PortfolioHolding;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Central application registry for instruments, portfolios, investor profiles,
 * and auditable simulation/optimization/recommendation/backtest runs.
 */
@Service
public class PlatformRegistryService {

    public record StoredPortfolio(
            String portfolioId,
            String name,
            String currency,
            List<PortfolioPositionSpec> positions
    ) {}

    public record PortfolioPositionSpec(
            String instrumentId,
            BigDecimal faceValue
    ) {}

    private final MarketDataFeedService marketData;
    private final Map<String, InstrumentMaster> instruments = new ConcurrentHashMap<>();
    private final Map<String, StoredPortfolio> portfolios = new ConcurrentHashMap<>();
    private final Map<String, InvestorProfile> investorProfiles = new ConcurrentHashMap<>();
    private final Map<String, LifecycleResult> lifecycleRuns = new ConcurrentHashMap<>();
    private final Map<String, OptimizationResult> optimizationRuns = new ConcurrentHashMap<>();
    private final Map<String, DecisionIntelligenceEngine.RecommendationReport> recommendations = new ConcurrentHashMap<>();
    private final Map<String, BacktestEngine.BacktestReport> backtests = new ConcurrentHashMap<>();

    public PlatformRegistryService(MarketDataFeedService marketData) {
        this.marketData = marketData;
        seedInstruments();
        seedDefaultPortfolio();
    }

    public List<InstrumentMaster> listInstruments() {
        return instruments.values().stream()
                .sorted(Comparator.comparing(InstrumentMaster::instrumentId))
                .toList();
    }

    public Optional<InstrumentMaster> getInstrument(String id) {
        return Optional.ofNullable(instruments.get(id));
    }

    public InstrumentMaster saveInstrument(InstrumentMaster inst) {
        instruments.put(inst.instrumentId(), inst);
        return inst;
    }

    public List<StoredPortfolio> listPortfolios() {
        return portfolios.values().stream()
                .sorted(Comparator.comparing(StoredPortfolio::portfolioId))
                .toList();
    }

    public Optional<StoredPortfolio> getPortfolio(String id) {
        return Optional.ofNullable(portfolios.get(id));
    }

    public StoredPortfolio savePortfolio(StoredPortfolio p) {
        portfolios.put(p.portfolioId(), p);
        return p;
    }

    public List<PortfolioHolding> resolveHoldings(StoredPortfolio portfolio) {
        List<PortfolioHolding> list = new ArrayList<>();
        for (PortfolioPositionSpec spec : portfolio.positions()) {
            InstrumentMaster inst = instruments.get(spec.instrumentId());
            if (inst == null) continue;
            MarketQuote q = marketData.getQuote(inst.instrumentId()).orElse(null);
            double y = q != null && q.yieldRate() != null ? q.yieldRate().doubleValue() : inst.terms().couponRate();
            double sp = q != null && q.creditSpreadBps() != null ? q.creditSpreadBps().doubleValue() : 0.0;
            DataQualityStatus status = q != null ? q.provenance().qualityStatus() : DataQualityStatus.UNAVAILABLE;
            list.add(new PortfolioHolding(inst, spec.faceValue(), y, sp, status));
        }
        return list;
    }

    public List<OptimizationRequest.CandidateBond> buildCandidateUniverse() {
        List<OptimizationRequest.CandidateBond> list = new ArrayList<>();
        for (InstrumentMaster inst : listInstruments()) {
            MarketQuote q = marketData.getQuote(inst.instrumentId()).orElse(null);
            double y = q != null && q.yieldRate() != null ? q.yieldRate().doubleValue() : inst.terms().couponRate();
            double sp = q != null && q.creditSpreadBps() != null ? q.creditSpreadBps().doubleValue() : 0.0;
            DataQualityStatus status = q != null ? q.provenance().qualityStatus() : DataQualityStatus.UNAVAILABLE;
            list.add(new OptimizationRequest.CandidateBond(inst, y, sp, status));
        }
        return list;
    }

    public InvestorProfile saveInvestorProfile(InvestorProfile profile) {
        String id = (profile.investorId() == null || profile.investorId().isBlank())
                ? "INV-" + UUID.randomUUID().toString().substring(0, 8)
                : profile.investorId();
        InvestorProfile saved = new InvestorProfile(
                id, profile.investmentAmount(), profile.horizonYears(), profile.annualIncomeRequirement(),
                profile.liquidityRequirement(), profile.riskTolerance(), profile.riskCapacity(),
                profile.minCreditRating(), profile.targetDurationMin(), profile.targetDurationMax(),
                profile.preferredCurrency(), profile.excludedSectors(), profile.targetReturnPct(),
                profile.taxProfile());
        investorProfiles.put(id, saved);
        return saved;
    }

    public Optional<InvestorProfile> getInvestorProfile(String id) {
        return Optional.ofNullable(investorProfiles.get(id));
    }

    public String saveLifecycleRun(LifecycleResult res) {
        String id = UUID.randomUUID().toString();
        lifecycleRuns.put(id, res);
        return id;
    }

    public Optional<LifecycleResult> getLifecycleRun(String id) {
        return Optional.ofNullable(lifecycleRuns.get(id));
    }

    public String saveOptimizationRun(OptimizationResult res) {
        String id = UUID.randomUUID().toString();
        optimizationRuns.put(id, res);
        return id;
    }

    public Optional<OptimizationResult> getOptimizationRun(String id) {
        return Optional.ofNullable(optimizationRuns.get(id));
    }

    public String saveRecommendation(DecisionIntelligenceEngine.RecommendationReport rep) {
        String id = UUID.randomUUID().toString();
        recommendations.put(id, rep);
        return id;
    }

    public Optional<DecisionIntelligenceEngine.RecommendationReport> getRecommendation(String id) {
        return Optional.ofNullable(recommendations.get(id));
    }

    public String saveBacktest(BacktestEngine.BacktestReport rep) {
        String id = rep.backtestId() != null && !rep.backtestId().isBlank()
                ? rep.backtestId() : UUID.randomUUID().toString();
        backtests.put(id, rep);
        return id;
    }

    public Optional<BacktestEngine.BacktestReport> getBacktest(String id) {
        return Optional.ofNullable(backtests.get(id));
    }

    private void seedInstruments() {
        register("IN0020250010", "7.10% GOI 2035", "GOI", "Government of India", IssuerType.SOVEREIGN,
                "SOVEREIGN", TaxClassification.GSEC_EXEMPT_TDS, "SOV", Seniority.SENIOR_SECURED,
                ListingStatus.LISTED, 10000, LiquidityTier.HIGH,
                BondTerms.fixed("IN0020250010", 0.0710, 2, LocalDate.of(2025, 4, 15), LocalDate.of(2035, 4, 15), DayCountConvention.THIRTY_360_US));

        register("IN0020230085", "7.18% GOI 2033", "GOI", "Government of India", IssuerType.SOVEREIGN,
                "SOVEREIGN", TaxClassification.GSEC_EXEMPT_TDS, "SOV", Seniority.SENIOR_SECURED,
                ListingStatus.LISTED, 10000, LiquidityTier.HIGH,
                BondTerms.fixed("IN0020230085", 0.0718, 2, LocalDate.of(2023, 8, 14), LocalDate.of(2033, 8, 14), DayCountConvention.THIRTY_360_US));

        register("IN0020240051", "7.02% GOI 2031", "GOI", "Government of India", IssuerType.SOVEREIGN,
                "SOVEREIGN", TaxClassification.GSEC_EXEMPT_TDS, "SOV", Seniority.SENIOR_SECURED,
                ListingStatus.LISTED, 10000, LiquidityTier.HIGH,
                BondTerms.fixed("IN0020240051", 0.0702, 2, LocalDate.of(2024, 6, 18), LocalDate.of(2031, 6, 18), DayCountConvention.THIRTY_360_US));

        register("INE001A08011", "7.75% HDFC Bank 2032", "HDFCBANK", "HDFC Bank Ltd", IssuerType.BANK,
                "BANKING", TaxClassification.TAXABLE, "AAA", Seniority.SENIOR_UNSECURED,
                ListingStatus.LISTED, 100000, LiquidityTier.HIGH,
                BondTerms.fixed("INE001A08011", 0.0775, 1, LocalDate.of(2022, 9, 15), LocalDate.of(2032, 9, 15), DayCountConvention.ACT_365F));

        register("INE020B08AA1", "7.90% REC Ltd 2029", "REC", "REC Limited", IssuerType.PSU,
                "POWER", TaxClassification.TAXABLE, "AAA", Seniority.SENIOR_SECURED,
                ListingStatus.LISTED, 100000, LiquidityTier.HIGH,
                BondTerms.fixed("INE020B08AA1", 0.0790, 1, LocalDate.of(2024, 3, 20), LocalDate.of(2029, 3, 20), DayCountConvention.ACT_365F));

        register("INE134E08LL2", "8.15% PFC 2028", "PFC", "Power Finance Corp", IssuerType.PSU,
                "POWER", TaxClassification.TAXABLE, "AA+", Seniority.SENIOR_SECURED,
                ListingStatus.LISTED, 100000, LiquidityTier.MEDIUM,
                BondTerms.fixed("INE134E08LL2", 0.0815, 2, LocalDate.of(2023, 5, 10), LocalDate.of(2028, 5, 10), DayCountConvention.ACT_365F));

        register("INE261F08DS4", "7.60% NABARD 2027", "NABARD", "NABARD", IssuerType.PSU,
                "FINANCIAL", TaxClassification.TAXABLE, "AAA", Seniority.SENIOR_UNSECURED,
                ListingStatus.LISTED, 100000, LiquidityTier.HIGH,
                BondTerms.fixed("INE261F08DS4", 0.0760, 1, LocalDate.of(2024, 1, 15), LocalDate.of(2027, 1, 15), DayCountConvention.ACT_365F));

        register("INE756I08252", "8.55% HDB Financial 2028", "HDBFS", "HDB Financial Services", IssuerType.NBFC,
                "NBFC", TaxClassification.TAXABLE, "AA", Seniority.SENIOR_UNSECURED,
                ListingStatus.LISTED, 100000, LiquidityTier.MEDIUM,
                BondTerms.fixed("INE756I08252", 0.0855, 2, LocalDate.of(2025, 2, 10), LocalDate.of(2028, 2, 10), DayCountConvention.ACT_365F));

        register("IN002026TB91", "364D GOI T-Bill 2027", "GOI", "Government of India", IssuerType.SOVEREIGN,
                "SOVEREIGN", TaxClassification.GSEC_EXEMPT_TDS, "SOV", Seniority.SENIOR_SECURED,
                ListingStatus.LISTED, 10000, LiquidityTier.HIGH,
                new BondTerms("IN002026TB91", com.yubiquant.engine.instrument.BondType.ZERO,
                        BigDecimal.valueOf(100), 0.0, 1, LocalDate.of(2026, 6, 15), LocalDate.of(2027, 6, 15),
                        DayCountConvention.ACT_365F, com.yubiquant.engine.calendar.BusinessDayConvention.UNADJUSTED,
                        "WEEKEND", false, false, null, null, 0, 0.0, null));

        register("INE090A08TN1", "8.30% ICICI Tier-2 2034", "ICICIBANK", "ICICI Bank Ltd", IssuerType.BANK,
                "BANKING", TaxClassification.TAXABLE, "AA+", Seniority.TIER_2,
                ListingStatus.LISTED, 100000, LiquidityTier.MEDIUM,
                BondTerms.fixed("INE090A08TN1", 0.0830, 1, LocalDate.of(2024, 7, 15), LocalDate.of(2034, 7, 15), DayCountConvention.ACT_365F));
    }

    private void register(String id, String name, String issuerId, String issuerName, IssuerType issuerType,
                          String sector, TaxClassification taxCls, String rating, Seniority seniority,
                          ListingStatus listing, double minLot, LiquidityTier liq, BondTerms terms) {
        instruments.put(id, new InstrumentMaster(
                id, id, name, issuerId, issuerName, issuerType, sector, "INR",
                BigDecimal.valueOf(100), taxCls, rating, seniority, listing,
                BigDecimal.valueOf(minLot), BigDecimal.valueOf(minLot), liq, terms,
                List.of(), List.of(), List.of()));
    }

    private void seedDefaultPortfolio() {
        portfolios.put("DESK-INR-CORE", new StoredPortfolio(
                "DESK-INR-CORE",
                "Institutional INR Core Fixed Income",
                "INR",
                List.of(
                        new PortfolioPositionSpec("IN0020250010", new BigDecimal("2500000")),
                        new PortfolioPositionSpec("IN0020230085", new BigDecimal("1500000")),
                        new PortfolioPositionSpec("INE001A08011", new BigDecimal("1500000")),
                        new PortfolioPositionSpec("INE020B08AA1", new BigDecimal("1200000")),
                        new PortfolioPositionSpec("INE134E08LL2", new BigDecimal("1000000")),
                        new PortfolioPositionSpec("INE261F08DS4", new BigDecimal("1000000")),
                        new PortfolioPositionSpec("INE756I08252", new BigDecimal("800000")),
                        new PortfolioPositionSpec("IN002026TB91", new BigDecimal("500000"))
                )
        ));
    }
}
