# BONDQ Architecture

BONDQ is organized as a layered Java 21 / Spring Boot 3.5 application with strict separation between pure quantitative math, application orchestration, persistence, and REST/UI presentation.

```text
                    NSE MARKET DATA
               WDM + Corporate Bond EOD
                          |
                          v
               Market Data Ingestion
          (NseMarketDataProvider + Orchestrator)
                          |
                          v
                Parsing and Validation
      (NseWdmZipParser, NseCorporateBondCsvParser)
                          |
                          v
             Canonical Market Data Layer
        (DataFreshnessEngine, SourceSelectionPolicy)
                          |
                          v
               PostgreSQL / Neon (V1-V4)
                          |
              +-----------+-----------+
              |                       |
              v                       v
       Market Reconciliation    Historical Records
              |                       |
              +-----------+-----------+
                          |
                          v
                 BONDQ QUANT ENGINE
            (com.yubiquant.engine.* - zero Spring/DB deps)
                          |
       +------------------+-------------------+
       |                  |                   |
       v                  v                   v
   Bond Pricing       Yield & Risk       Portfolio Analytics
       |                  |                   |
       +------------------+-------------------+
                          |
               +----------+----------+
               |                     |
               v                     v
          Demand Model          Credit Analytics
               |                     |
               v                     |
        Clearing Solver              |
               |                     |
               +----------+----------+
                          |
                          v
                    REST APIs
             (RFC 7807 + OpenAPI + Actuator)
                          |
                          v
                  BONDQ DASHBOARD
              (Static HTML/CSS/JS)
                          |
                          v
                  OFFLINE EVALUATION
               (EvaluationRunner.java)
```

## Module Responsibilities

| Package | Responsibility | External Dependencies |
|---|---|---|
| `com.yubiquant.engine.*` | Cashflows, day-count conventions, pricing, yield solver, risk, curves, portfolio analytics, credit risk, demand elasticity & clearing solver, invariants | Pure JDK 21 only |
| `com.yubiquant.application.*` | `ValuationService`, `CurveService`, `DemandService`, `CanonicalMarketDataService`, `AutomatedIngestionOrchestrator`, `GsecYieldCurveBuilder`, `FinancialAccuracyAuditService` | Spring, JDBC (optional) |
| `com.yubiquant.infrastructure.*` | `InMemory*Store` (`default` profile) and `Jdbc*Store` (`postgres` profile, Flyway `V1`–`V4`) | PostgreSQL / Flyway |
| `com.yubiquant.api.*` | Versioned REST controllers, Jakarta Bean Validation, RFC 7807 `ProblemDetailsHandler`, `CorrelationIdAndSecurityFilter` | Spring Web |
| `com.yubiquant.runner` | `EvaluationRunner` — credential-free offline verification of pricing, parity, determinism, demand, curves, and replay | Spring Boot |
