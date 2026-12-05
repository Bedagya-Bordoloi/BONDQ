# Key Engineering Decisions

1. **Convention-Aware Pricing (`30E/360` for G-Secs vs `ACT/365F` for Corporate Bonds)**
   - **Problem**: Using a single universal day-count convention produces systematic clean-price and accrued-interest drift.
   - **Decision**: Route `GS` instruments to `THIRTY_E_360` (FIMMDA/RBI convention) and corporate bonds to `ACT_365F` (`ACTUALby365`).
   - **Benefit & Trade-off**: Reduced WDM median yield error to `0.34 bps`; requires explicit convention metadata per instrument.

2. **Independent Analytical Reference Alongside QuantLib Parity**
   - **Problem**: Self-referential tests can miss convention bugs shared by two methods in the same codebase.
   - **Decision**: Maintain both `500/500` QuantLib parity fixtures and a zero-dependency analytical reference (`WorkstreamBIndependentReferenceTest`).
   - **Benefit & Trade-off**: Proved `10^-9` agreement on `ACT_365F`, `ACT_360`, `THIRTY_E_360`, and `THIRTY_360_US`; requires maintaining separate reference formulas.

3. **Strict EOD Provenance (Never Labelling EOD as `LIVE`)**
   - **Problem**: Ingesting a recent EOD file can tempt systems to mark quotes as `LIVE`.
   - **Decision**: `DataFreshnessEngine` clamps EOD delivery to `EOD` and simulated fixtures to `DELAYED`/`STALE`.
   - **Benefit & Trade-off**: Prevents stale/EOD data from masquerading as real-time quotes in downstream pricing or UI.

4. **Quarantining Missing-Schedule Partly-Paid (`PP` / `STRPP`) Bonds**
   - **Problem**: `INE020B08GP8` (₹20 paid-up) produced a `79.83` price discrepancy when priced as a ₹100 bullet.
   - **Decision**: Explicitly quarantine `PP`/`STRPP` instruments (`partly_paid_missing_schedule`) when paid-up schedules are absent.
   - **Benefit & Trade-off**: Eliminates misleading valuations at the cost of excluding 26 trades until paid-up schedules are supplied.

5. **Scenario-Based Price Elasticity (Not Claiming Empirical Order-Book Calibration)**
   - **Problem**: NSE EOD files only report executed trade volume (matched equilibrium), not demand/supply schedules.
   - **Decision**: Classify `ElasticityEstimator` and `ElasticityFit.scenario` as `SCENARIO-BASED` and add bracketed equilibrium validation in `ClearingPriceSolver.solveEquilibrium`.
   - **Benefit & Trade-off**: Economically honest and mathematically sound without overclaiming empirical identification.

6. **Removing Unconnected Provider Stubs from Active Architecture**
   - **Problem**: Unconnected RBI/CCIL/Intraday/Realtime classes created architectural clutter and `UNAVAILABLE` UI noise.
   - **Decision**: Remove unconnected provider implementations while retaining `CanonicalMarketObservation`, `DataFreshnessEngine`, and `SourceSelectionPolicy`.
   - **Benefit & Trade-off**: Focused, truthful NSE EOD product while preserving extensibility for future authorized feeds.

7. **Eliminating Duplicate Schedule Builds & Trace Allocations in `PortfolioAnalyticsEngine`**
   - **Problem**: `portfolioAggregation1k` took `354.34 ms/op` and allocated `41.27 MB/op`.
   - **Decision**: Reuse `PricingContext` via `CreditRiskCalculator.analyzeWithContext`, pass `null` trace in hot loops, and use primitive `double[]` in `PortfolioCreditRiskAnalyzer`.
   - **Benefit & Trade-off**: `3.41x` faster (`104.01 ms/op`) and `25%` less allocation (`30.94 MB/op`) with bit-for-bit identical results.
