# Problem 1 — High-Precision Bond Pricing Engine

Candidate Name: [USER TO COMPLETE]
Institution & Roll Identifier: [USER TO COMPLETE]
GitHub Repository Link: [USER TO COMPLETE]
Target Commit Hash: [INSERT ACTUAL FROZEN SHA]

## 1. Problem Definition
Institutional fixed-income platforms require deterministic bond valuation, yield solving, risk sensitivities, yield-curve construction, and market-data provenance. Small convention mismatches (day-count, settlement lag, clean/dirty quoting) or silent acceptance of invalid terms cause material pricing errors.

## 2. Solution Approach and Use Case
BONDQ implements a pure Java 21 quantitative pricing engine paired with an NSE historical EOD market-data pipeline (`wdmlist`, `dly*`, `Corporate_bond_report_*`, `cbm_trd*`). It ingests and reconciles daily security masters, builds no-arbitrage G-Sec benchmark curves, computes corporate credit spreads, and supports portfolio risk and scenario-based clearing-price analysis.

## 3. UI Design
BONDQ serves a zero-build static HTML/CSS/JS dashboard from Spring Boot (`/`), alongside OpenAPI (`/swagger-ui.html`) and Actuator (`/actuator/health`). The dashboard displays portfolio KPIs, interactive bond pricing, lifecycle/credit/optimizer tools, and a Genuine NSE Market Data & Reconciliation panel (`EOD` provenance badges, `+18 / -27 / Δ13` reconciliation). Ten Playwright E2E journeys verify UI-to-API parity and failure recovery.

## 4. System Architecture and Technical Approach
- **Domain Core (`com.yubiquant.engine.*`)**: Pure Java 21 modules for `BondTerms`, `CashFlowGenerator` (regular + short/long first/final stubs), 6 day-count conventions (`ACT/360`, `ACT/365F`, `ACT/ACT ICMA`, `ACT/ACT ISDA`, `30/360 US`, `30E/360`), `PriceFromYield`, `BracketedNewtonSolver`, `RiskCalculator`, `DiscountCurve`, `ElasticityEstimator`, and `ClearingPriceSolver`.
- **Application & Persistence**: `CanonicalMarketDataService`, `AutomatedIngestionOrchestrator`, `GsecYieldCurveBuilder`, and Flyway `V1–V4` on Neon PostgreSQL 18.7 (with in-memory offline fallback).

## 5. Invariants, Concurrency and Edge Conditions
- **Invariants**: `clean = dirty - accrued` (`I1`), non-increasing discount factors (`I11`), anti-lookahead (`marketDate <= asOfDate`), and `Invariants.finite(...)`.
- **Edge Conditions**: Partly-paid (`PP`/`STRPP`) bonds without paid-up schedules are explicitly quarantined (`26` trades); `ClearingPriceSolver.solveEquilibrium` detects tangential roots, multiple roots, discontinuities, and no-equilibrium intervals.
- **Concurrency**: Stateless engine math verified bit-for-bit identical across `1/4/16/64` threads (`2,000` bonds) and 8-thread concurrent Neon writes.

## 6. Empirical Benchmarks and Performance Metrics
- **Accuracy**: `500/500` QuantLib parity; `3,500` jqwik checks; `< 10^-8` independent analytical parity (`max 8.80e-09` within `10^-6` test tolerance, `PRICE_SCALE = 8`) across 4 conventions; `0.0` round-trip error across 32 stub/yield cases. NSE WDM `54` priced (**0.34 bps** median yield error); Corporate `415` plain-vanilla priced (**8.84 bps** median yield error).
- **Fresh JMH (`5w/5i/3f`, `-prof gc`)**: `priceOnly` **0.485 µs/op** (`0.0 B/op`), `yieldSolve` **7.504 µs/op**, `portfolioAggregation1k` **104.01 ms/op** (`30.94 MB/op`, **3.41x** faster and **-25.0%** allocation vs `354.34 ms` / `41.27 MB` baseline), `elasticityEstimation` **0.237 µs/op**, `clearingPriceSolving` **1.552 µs/op**.
- **Scale & E2E**: JVM 100k positions in **1,308.66 ms** (`76,414 pos/s`); Playwright **10/10** E2E passed.

## 7. Trade-Off Analysis and Scalability Limits
- **Java 21 vs Python**: Chosen for static invariant enforcement and sub-microsecond hot loops.
- **Context Reuse vs Re-allocation**: Sharing `PricingContext` with `CreditRiskCalculator.analyzeWithContext` and primitive `double[]` in Monte Carlo VaR cut 1k-portfolio latency by `70.7%`.
- **Limitations**: NSE EOD lacks order-book depth (elasticity is scenario-based); `1,004` OTC corporate ISINs lack NSE NTRP masters; live `k6` was not rerun on this host.

## 8. AI Assistance Audit Log
AI coding assistants were used for parser scaffolding, test generation, and documentation cleanup.
- **Genuine AI Error Detected**: During G-Sec yield-curve integration, the initial `GsecYieldCurveBuilder` passed all raw WDM `GS` yields (including a `3.17%` illiquid/special outlier) into `CurveSnapshot` and passed 3 arguments to `CurvePoint(int, double)`, causing a compile error and an `I11` rejection (`discount factor increases at 493d`).
- **Diagnosis & Fix**: Caught by `YieldCurveIntegrationTest` (`StaleSnapshotException: I11`). Fixed by enforcing `4.5%–12.0%` G-Sec plausibility bounds and rejecting negative implied forward rates ($z_i t_i < z_{i-1} t_{i-1}$), producing valid `26`-node (`03-Dec`) and `30`-node (`04-Dec`) curves verified by `YieldCurveIntegrationTest` and `NeonPostgresIntegrationTest`.
