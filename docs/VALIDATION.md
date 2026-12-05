# Validation & Accuracy Evidence

## 1. Quantitative & Independent Reference Checks

| Suite | Scope | Measured Result |
|---|---|---|
| **QuantLib Parity (`ParityRunner`)** | `tests/parity/quantlib_reference.csv` | **500/500** within tolerance (`price 1e-6`, `accrued 1e-8`, `duration 1e-6`, `convexity 1e-4`) |
| **Independent Analytical Reference (`WorkstreamBIndependentReferenceTest`)** | `ACT_365F`, `ACT_360`, `THIRTY_E_360`, `THIRTY_360_US`, `ZERO` | Max clean/dirty/accrued diff **`8.80e-09`** (`< 10^-8`, within `10^-6` test tolerance & `PRICE_SCALE = 8`); max yield diff **`<= 9.71e-12 bps`** |
| **Round-Trip Precision (`PillarOneCorrectnessTest`)** | 32 cases (short/long first/final stubs, zero, floating, `1e9` notional, `-1.5%`–`45%` yields) | Mean & max Price -> Yield -> Price error = **`0.0`** |
| **Property-Based (`InvariantPropertiesTest`)** | 7 financial & day-count invariants (`500` tries each, seed `20261206`) | **3,500/3,500** checks passed |
| **Clearing Solver Adversarial (`Workstream1ClearingAdversarialTest`)** | Boundaries, multiple roots, tangential roots, step discontinuities, exceptions, overflow | **2/2** test methods passed |

## 2. NSE Market-Data Accuracy & Quarantine (`FinancialAccuracyAuditTest`)

| Dataset | Matched | Priced | Quarantined / Excluded | Unmatched | Clean Price MAE | Median AE | RMSE | Median Yield AE |
|---|---:|---:|---:|---:|---:|---:|---:|---:|
| **NSE WDM (`dly0312` + `dly0412`)** | 64 / 64 | **54** | 10 (T-Bills/zero) | 0 | **0.0240** | **0.0075** | **0.0416** | **0.34 bps** |
| **NSE Corporate (`cbm_trd20261203/04`)** | 526 / 1,530 | **415** | 111 (`26` PP/STRPP, `62` zero, `21` matured, `2` dates) | 1,004 (non-NSE master) | **0.4287** | **0.0643** | **1.2979** | **8.84 bps** |

- Partly-paid (`PP`) and `STRPP` bonds are explicitly quarantined (`partly_paid_missing_schedule`) rather than misleadingly priced as ₹100 bullets.
- Remaining top corporate outlier (`INE01XO07017`) is an amortizing NCD without an amortization schedule in the NSE CSV.

## 3. Browser E2E, Regression Count & Database Integration

- **Maven + Neon Suite (`180/180` passed)**: Previously `182` tests; `2` provider-specific tests (`IntradayAdapterTest` and `ThreePhaseMarketDataTest.phase2And3_...`) were removed when the unconnected `IntradayMarketDataAdapter` and `RealtimeMarketDataGateway` stubs were removed during architecture cleanup.
- **Playwright E2E (`tests/e2e/test_bondq_e2e.py`)**: **10/10** user journeys passed, including 5-record real NSE API-to-UI traceability and simulated API failure recovery. Screenshot: [dashboard_real_nse.png](screenshots/dashboard_real_nse.png).
- **Neon PostgreSQL (`NeonPostgresIntegrationTest`)**: Flyway `V1–V4` verified on `public` and isolated `bondq_flyway_scratch` schema, append-only triggers, and 8-thread concurrent writes.
