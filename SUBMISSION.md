**Submission Header:** Problem 1 — High-Precision Bond Pricing Engine  
**Candidate Name:** Bedagya Bordoloi  
**Institution & Roll Identifier:** Vellore Institute of Technology, Andhra Pradesh | 23BCE8368  
**GitHub Repository Link:** https://github.com/Bedagya-Bordoloi/BONDQ  
**Target Commit Hash:** `0bcf2f7247814b0c018b21f565d50c0c188ea52a`

## 1. Problem Definition
Institutional fixed-income platforms require deterministic bond valuation, yield solving, risk sensitivities, yield-curve construction, and demand-based clearing-price analysis. Small convention mismatches (day-count fractions, settlement lags, irregular stubs, clean/dirty quoting) or unvalidated market data cause material pricing and risk errors.

## 2. Solution Approach with Use Case
1. **Market-Data Ingestion**: Ingests NSE Wholesale Debt Market (WDM instrument master and daily trade archives) and Corporate Bond (NTRP security master reports and daily trade files) EOD datasets, validating integrity, SHA-256 hashes, and freshness (`EOD`/`STALE`/`REJECTED`).
2. **Schedule & Convention Pricing**: Generates exact cashflows across regular and irregular (short/long first/final) periods using six day-count conventions (`ACT/360`, `ACT/365F`, `ACT/ACT ICMA`, `ACT/ACT ISDA`, `30/360 US`, `30E/360`).
3. **Risk, Curve & Demand Clearing**: Solves YTM, duration, convexity, DV01, G-Sec benchmark curves, corporate credit spreads, portfolio analytics, and scenario-based demand-elasticity clearing ($`D(P^*) = S(P^*)`$).
- **Decision Trade-Off**: Chose deterministic left-to-right `double` discounting + `BigDecimal` (`PRICE_SCALE = 8`) assembly over pure `BigDecimal.pow`, gaining microsecond latency while preserving exact `dirty = clean + accrued`.

## 3. User Interface Design
Spring Boot serves a zero-build static HTML/CSS/JS dashboard at the root URL (`http://localhost:8080/`) with portfolio KPIs, an interactive bond pricer, lifecycle/credit/optimizer panels, and a Genuine NSE Market Data & Reconciliation panel (`EOD` badges, `+18 / -27 / Δ13` daily diff), backed by OpenAPI (`/swagger-ui.html`) and RFC 7807 errors.

## 4. System Architecture & Technical Approach
- **Domain Core (`com.yubiquant.engine.*`)**: Pure Java 21 modules with zero framework/DB dependencies.
- **Pricing & Solver**: `PricingContext` precomputes cashflows and accrual times once per settlement date; `BracketedNewtonSolver` uses analytic `PriceFromYield.derivative` inside a safeguarded bracket.
- **Demand & Clearing**: `ElasticityEstimator` fits $\ln Q = a - \varepsilon \ln P$ via OLS; `ClearingPriceSolver.solveEquilibrium` scans a 64-interval grid + bracketed bisection (`1e-12` tol) to find $Z(P^*) = D(P^*) - S(P^*) = 0$, detecting boundaries, tangential roots, discontinuities, and no-equilibrium intervals.

## 5. Invariants, Concurrency & Edge Conditions
- **Invariants**: `clean = dirty - accrued` (`I1`), non-increasing discount factors (`I11`), anti-lookahead (`marketDate <= asOfDate`), and `Invariants.finite(...)`.
- **Edge Cases**: Partly-paid (`PP`/`STRPP`) bonds without paid-up schedules are quarantined (`26` NSE trades); matured/invalid terms throw typed `EngineException`s.
- **Concurrency**: Stateless engine math verified bit-for-bit identical across `1/4/16/64` threads (`2,000` bonds) and 8-thread concurrent Neon PostgreSQL writes.

## 6. Empirical Benchmarks & Performance Metrics
*(Environment: Windows 11, OpenJDK `21.0.13.1+2-LTS`, 8 cores; JMH `1.37`, `5` warmup / `5` measurement, `3` forks, `-prof gc`.)*
- **Accuracy**: `500/500` QuantLib parity; `3,500` jqwik checks; `< 10^-8` independent analytical parity (`max 8.80e-09` within `10^-6` tolerance); `0.0` round-trip error across 32 stub/yield cases. NSE WDM `54` priced (`0.34 bps` median yield error); Corporate `415` plain-vanilla priced (`8.84 bps` median yield error).
- **JMH Throughput & Allocation**: `priceOnly` **0.485 µs/op** (`0.0 B/op`), `yieldSolve` **7.504 µs/op**, `portfolioAggregation1k` **104.01 ms/op** (`30.94 MB/op`, **3.41x** faster and **-25.0%** allocation vs `354.34 ms` / `41.27 MB` baseline), `elasticityEstimation` **0.237 µs/op**, `clearingPriceSolving` **1.552 µs/op**.
- **Scale & E2E**: 100k positions in **1,308.66 ms** (`76,414 pos/s`); **10/10** Playwright E2E passed.

## 7. Trade-Off Analysis & Scalability Limits
- **Trade-Offs**: Context reuse (`CreditRiskCalculator.analyzeWithContext`) and primitive `double[]` Monte Carlo arrays cut 1k-portfolio latency by `70.7%` without sacrificing auditability; NSE elasticity remains scenario-based due to absent order-book depth.
- **10× Bottleneck & Remediation**: At 10× portfolio scale (10k–100k holdings), `PortfolioAnalyticsEngine` still allocates ~30.9 MB per 1k positions (`HoldingAnalytics`, `CreditSpreadCurve`, `BigDecimal`) and runs 2,000-path Monte Carlo single-threaded. Remediation: pool/reuse immutable `CreditSpreadCurve` per issuer-rating and shard Monte Carlo paths across virtual/worker threads with deterministic per-path seeds.

## 8. AI Assistance Audit Log (Mandatory)
- **Tools Used**: Antigravity (Google DeepMind coding assistant) for parser scaffolding, test generation, and documentation cleanup.
- **Flawed AI Logic Diagnosed & Fixed**: During G-Sec curve integration, the initial AI-generated `GsecYieldCurveBuilder` fed raw WDM `GS` yields (including a `3.17%` illiquid outlier) directly into `CurveSnapshot` and passed 3 arguments to `CurvePoint(int, double)`, causing a compile error and an `I11` rejection (`discount factor increases at 493d`). Caught by `YieldCurveIntegrationTest` (`StaleSnapshotException: I11`). Fixed by enforcing `4.5%–12.0%` G-Sec plausibility bounds and rejecting negative implied forward rates ($z_i t_i < z_{i-1} t_{i-1}$), producing valid `26`-node (`03-Dec`) and `30`-node (`04-Dec`) curves verified by `YieldCurveIntegrationTest` and `NeonPostgresIntegrationTest`.
