# BONDQ
### Bond Quantification Engine

A deterministic bond-pricing and quantitative analytics engine built around Indian bond-market data, convention-aware cashflow modelling, risk analytics, and demand-based clearing-price analysis.

**Stack:** Java 21 · Spring Boot 3.5.16 · Maven · PostgreSQL (Neon) · JMH 1.37 · jqwik · QuantLib Reference Fixtures · Playwright

---

## 1. The Problem

Bond valuation is not simply discounting a fixed coupon stream. Accurate fixed-income pricing requires explicit handling of coupon schedules, day-count conventions (`ACT/360`, `ACT/365F`, `ACT/ACT ICMA`, `ACT/ACT ISDA`, `30/360 US`, `30E/360`), settlement dates, accrued interest, clean vs dirty quoting, yield compounding, irregular first/final stubs, and partly-paid or amortizing structures. Market-data records likewise require integrity checks, source provenance, freshness classification, and date-to-date reconciliation before entering valuation workflows.

BONDQ addresses these requirements with a pure-Java quantitative engine and an automated NSE historical EOD ingestion pipeline.

---

## 2. What BONDQ Does

- **Quantitative Engine (`com.yubiquant.engine.*` and subpackages)**: Deterministic fixed/zero/floating-rate pricing, regular and irregular cashflow schedule generation, safeguarded yield-to-maturity solving, Macaulay/modified duration, convexity, DV01, key-rate durations, credit spread & ECL analytics, and portfolio aggregation.
- **Market Data (`com.yubiquant.application.marketdata.*`)**: NSE Wholesale Debt Market (`wdmlist`, `dly*`) and Corporate Bond (`Corporate_bond_report_*`, `cbm_trd*`) EOD ingestion, SHA-256 idempotency, freshness validation (`EOD` / `DELAYED` / `STALE` / `REJECTED`), historical instrument snapshots, and daily reconciliation.
- **Demand & Clearing (`com.yubiquant.engine.demand.*`)**: Constant-elasticity demand fitting ($Q(P) = Q_0 (P/P_0)^{-\varepsilon}$), proceeds-maximizing clearing, and bracketed equilibrium root-finding ($D(P^{\ast}) = S(P^{\ast})$) under scenario-based assumptions.
- **Application & Evaluation**: Spring Boot REST APIs (RFC 7807 errors, OpenAPI/Swagger, Actuator), static HTML/JS dashboard with NSE EOD & reconciliation views, PostgreSQL persistence (`Flyway V1–V4`), and a credential-free offline `EvaluationRunner`.

---

## 3. Why BONDQ Is Different

- **Convention-Aware Valuation**: Routes Indian Government Securities (`GS`) to `30E/360` and corporate bonds to `ACT/365F` rather than applying a single universal rule.
- **Independent Quantitative Validation**: Checked against 500 QuantLib reference cases and a zero-dependency analytical reference implementation across four day-count conventions.
- **Real Indian Market Data**: Ingests and reconciles genuine NSE WDM and Corporate Bond EOD datasets (`2026-12-03` and `2026-12-04`) with quarantine rules for missing-schedule partly-paid (`PP`/`STRPP`) bonds.
- **Profiled Performance Engineering**: Reduced 1,000-position portfolio aggregation latency from `354.34 ms/op` to `104.01 ms/op` (`3.41x` speedup) and allocation from `41.27 MB/op` to `30.94 MB/op` (`-25.0%`) under JMH with GC profiling.

---

## 4. Quantitative Formulations

- **Bond Present Value & Clean/Dirty Price**:
  $$P_{\mathrm{dirty}} = \sum_{i=1}^{n} CF_i \cdot \left(1 + \frac{y}{m}\right)^{-m t_i}, \qquad P_{\mathrm{dirty}} = P_{\mathrm{clean}} + AI, \qquad AI = F \cdot c \cdot \alpha$$
- **Yield-to-Maturity**: Solved numerically via `BracketedNewtonSolver` using analytic derivatives (`PriceFromYield.derivative`) inside a safeguarded bracket.
- **Duration & Convexity**:
  $$D_M = \frac{\sum_i t_i \, PV(CF_i)}{P_{\mathrm{dirty}}}, \qquad D_{\mathrm{mod}} = \frac{D_M}{1 + y/m}$$
  Convexity uses the exact second derivative of the periodic discount factor divided by $P_{\mathrm{dirty}}$.
- **Price Elasticity & Clearing Equilibrium (Scenario-Based):**

$$
\epsilon = -\frac{dQ}{dP}\frac{P}{Q},
\qquad
Q(P)=Q_0\left(\frac{P}{P_0}\right)^{-\epsilon}
$$

$$
Z(P^{\ast})=D(P^{\ast})-S(P^{\ast})=0
$$

`ElasticityEstimator` and `ClearingPriceSolver` are explicitly classified as **scenario-based** because NSE EOD files report executed trade volumes rather than order-book demand/supply schedules.

---

## 5. Data Pipeline & Verification Summary

```text
NSE EOD Files (WDM ZIPs + Corporate Bond CSVs)
     |
     v
Format, Integrity & SHA-256 Validation
     |
     v
WDM & Corporate Bond Parsers -> Canonical Models -> PostgreSQL / Neon (V1-V4)
     |                                                     |
     v                                                     v
Reconciliation (+18 / -27 / Δ13) <-----> Pricing, Yield Curve & Analytics APIs
```

- **Verified NSE Dataset Evaluation**: Evaluation used verified NSE WDM and Corporate Bond EOD datasets (`10,629` WDM master instruments on `2026-12-04`, `64` WDM daily trades on `2026-12-03` & `2026-12-04`, `3,705` / `3,696` corporate bond master snapshots, and `788` / `742` corporate bond trades). Raw exchange files are excluded from this repository; filenames, SHA-256 checksums, and retrieval instructions are provided in [datasets/nse/README.md](datasets/nse/README.md).
- **Validation Results**: `500/500` QuantLib parity within tolerance; `3,500` jqwik property checks; `< 10^-8` independent analytical parity (measured max `8.80e-09` within `10^-6` test tolerance and `PRICE_SCALE = 8`) across `ACT_365F`, `ACT_360`, `THIRTY_E_360`, and `THIRTY_360_US`; WDM median yield error `0.34 bps` (`54` priced); Corporate median yield error `8.84 bps` (`415` plain-vanilla priced, `26` PP/STRPP quarantined); `10/10` Playwright E2E journeys.

NSE EOD records are displayed separately from fallback/sample instrument data. The dashboard's simulated historical yield path is not presented as a live market-data feed.

![BONDQ Dashboard with Real NSE EOD Data](docs/screenshots/dashboard_real_nse.png)

---

## 6. Performance Engineering (JMH `1.37`, `5w/5i/3f`, `-prof gc`)

| Benchmark | Before Optimization | After Optimization | Change |
|---|---:|---:|---|
| `portfolioAggregation1k` | `354.34 ms/op` (`41.27 MB/op`) | **`104.01 ms/op`** (`30.94 MB/op`) | **`3.41x` faster (`-70.7%` latency), `-25.0%` alloc** |
| `portfolioOptimization` | `5.41 ms/op` | **`1.61 ms/op`** | **`3.36x` faster** |
| `priceOnly` | `0.678 µs/op` (`0.0 B/op`) | **`0.485 µs/op`** (`0.0 B/op`) | `1.40x` faster |
| `yieldSolve` | `10.800 µs/op` | **`7.504 µs/op`** | `1.44x` faster |

Separate JVM scale runs (`PillarThreeElasticityAndScaleTest`, `PriceFromYield` + `RiskCalculator` loop) measured `100,000` positions in `1,308.66 ms` (`76,414 pos/s`). See [docs/PERFORMANCE.md](docs/PERFORMANCE.md).

---

## 7. Architecture

```mermaid
flowchart LR
    NSE["NSE WDM & Corp Bond EOD"] --> Ingest["AutomatedIngestionOrchestrator & CanonicalMarketDataService"]
    Ingest --> Engine["Pure Java 21 Quant Engine"]
    Ingest --> DB["PostgreSQL / Neon (V1-V4)"]
    Engine --> API["Spring Boot REST APIs"]
    API --> UI["BONDQ Dashboard"]
    Engine --> Eval["Offline EvaluationRunner"]
```

---

## 8. Quick Start

**Requirements:** JDK 21 (`JAVA_HOME` configured) and Maven Wrapper (`./mvnw` or `.\mvnw.cmd`).

- **Offline Evaluation Demo (no database or API keys required):**
  ```bash
  ./mvnw -B -DskipTests package && java -jar target/bondq-1.0.0.jar --yubiquant.evaluation=true --spring.profiles.active=default
  ```
- **Run Full Test Suite (offline stores):**
  ```bash
  ./mvnw verify
  ```
- **Run with Neon / PostgreSQL (configure `.env` from `.env.example` first):**
  ```bash
  ./mvnw verify -Ppostgres-tests
  ```
- **Run Browser E2E (Playwright):**
  ```bash
  python -m pytest tests/e2e -v
  ```
- **Run JMH Benchmarks:**
  ```bash
  ./benchmarks/jmh/run.sh -wi 5 -i 5 -f 3 -prof gc
  ```

---

## 9. Repository Structure

```text
├── README.md
├── SUBMISSION.md
├── .env.example
├── pom.xml
├── mvnw / mvnw.cmd / .mvn/
├── src/
│   ├── main/java/com/yubiquant/   # engine, application, infrastructure, api, runner
│   ├── main/resources/            # db/migration (V1-V4), static dashboard
│   ├── jmh/java/com/yubiquant/    # JMH microbenchmarks
│   └── test/java/com/yubiquant/   # unit, parity, adversarial, jqwik, Neon tests
├── tests/                         # QuantLib parity fixtures & Playwright E2E
├── benchmarks/                    # JMH runner & JSON/TXT results
├── datasets/nse/                  # Historical NSE WDM & Corporate Bond EOD datasets
└── docs/                          # Architecture, Methodology, Performance, Validation, Market Data, Decisions
```

---

## 10. Limitations, Roadmap & References

- **Limitations**: Market data is historical NSE EOD (`2026-12-03`–`2026-12-04`), not a live feed; demand elasticity is scenario-based; partly-paid (`PP`/`STRPP`) and amortizing bonds require explicit schedules; `portfolioAggregation1k` still allocates ~30.94 MB/op; live `k6` was not rerun on this host.
- **Roadmap**: Add paid-up/amortization schedule ingestion, reduce per-holding object allocation in `PortfolioAnalyticsEngine`, and integrate authorized intraday feeds when licensed.
- **References**: QuantLib fixed-income conventions (`tests/parity/quantlib_reference.csv`), ISDA 2006 Definitions (day-count fractions), and NSE India WDM & Corporate Bond EOD public report schemas.
- **Further Docs**: [Architecture](docs/ARCHITECTURE.md) · [Methodology](docs/QUANTITATIVE_METHODOLOGY.md) · [Performance](docs/PERFORMANCE.md) · [Validation](docs/VALIDATION.md) · [Market Data](docs/MARKET_DATA.md) · [Decisions](docs/ENGINEERING_DECISIONS.md)
