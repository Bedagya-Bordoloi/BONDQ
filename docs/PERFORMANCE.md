# Performance & Allocation Engineering

**Test Environment:** Windows 11, OpenJDK `21.0.13.1+2-LTS` (Eclipse Temurin, 64-Bit Server VM), 8 cores.  
**JMH Configuration:** JMH `1.37`, `5` warmup iterations (`500 ms`), `5` measurement iterations (`500 ms`), `3` independent forks, `-prof gc`, `cache=true`.

## 1. Before / After JMH Comparison (`benchmarks/results/jmh-fresh.json` vs `jmh-optimized.json`)

| Benchmark | Before Mean (µs/op) | After Mean (µs/op) | Speedup | Before Alloc (B/op) | After Alloc (B/op) | Alloc Change |
|---|---:|---:|---:|---:|---:|---:|
| **`portfolioAggregation1k`** | **354,341.93 ± 105,828.94** | **104,005.25 ± 2,561.81** | **3.41x** | **41,269,377.8** (41.27 MB) | **30,944,091.6** (30.94 MB) | **-25.0%** |
| `portfolioOptimization` | 5,407.41 ± 1,430.34 | 1,607.43 ± 174.73 | 3.36x | 834,636.3 | 695,093.5 | -16.7% |
| `priceOnly` | 0.678 ± 0.135 | 0.485 ± 0.013 | 1.40x | 0.0 | 0.0 | 0.0 B/op |
| `yieldSolve` | 10.800 ± 2.295 | 7.504 ± 0.181 | 1.44x | 878.9 | 905.5 | ~unchanged |
| `risk` | 8.655 ± 0.504 | 7.761 ± 0.594 | 1.12x | 1,355.3 | 1,355.3 | unchanged |
| `schedule` | 8.418 ± 0.226 | 7.408 ± 0.192 | 1.14x | 14,727.8 | 14,727.8 | unchanged |

Additional fresh JMH baselines (`jmh-fresh.json`): `curveConstructionAndDiscountFactor` `0.071 µs/op` (`112 B/op`), `elasticityEstimation` `0.237 µs/op` (`168 B/op`), `clearingPriceSolving` `1.552 µs/op` (`48 B/op`), `xirrSolve` `2.281 µs/op` (`1,888 B/op`), `creditRiskAnalysis` `15.325 µs/op`, `keyRateDurations` `44.586 µs/op`, `lifecycleSimulation` `109.474 µs/op`.

## 2. Optimizations Applied

1. Added `CreditRiskCalculator.analyzeWithContext(..., PricingContext ctx, ..., boolean includeTrace)` so `PortfolioAnalyticsEngine` reuses the already-built `PricingContext` instead of regenerating 1,000 `Bond` and `List<CashFlow>` schedules.
2. Passed `null` for `CalculationTrace` in `PortfolioAnalyticsEngine` hot loops instead of allocating and discarding 1,000 trace objects.
3. Replaced `List<Double>` with primitive `double[]` + `Arrays.sort` in `PortfolioCreditRiskAnalyzer` Monte Carlo loss aggregation, preserving identical `Random(seed)` outputs.

*Note: `portfolioAggregation1k` still allocates ~30.94 MB/op across 1,000 `HoldingAnalytics`, `CreditSpreadCurve`, `HazardCurve`, and `BigDecimal` objects; further reduction remains a future optimization target.*

## 3. JVM Scale Benchmark (`PillarThreeElasticityAndScaleTest`)

Measures `PriceFromYield.price` + `RiskCalculator.compute` on a 10-year semi-annual bond after JIT warmup (separate workload from full `PortfolioAnalyticsEngine`):
- `1,000` positions: **`30.83 ms`** (`32,437 pos/s`, heap delta `7.00 MB`)
- `10,000` positions: **`269.95 ms`** (`37,043 pos/s`, heap delta `10.47 MB`)
- `100,000` positions: **`1,308.66 ms`** (`76,414 pos/s`, heap delta `31.01 MB`)

## 4. Historical k6 HTTP Load Results (`benchmarks/results/k6-*.json`)

`k6` CLI is not installed on the current Windows host, so live k6 execution was not rerun. Historical artifacts in `benchmarks/results/` recorded: Smoke `p95 = 7.45ms`, Load (`100 VUs`) `0.00%` errors / `p95 = 7.31ms`, Stress (`200 VUs`) `0.00%` errors / `p95 = 12.14ms`, Endurance (`50 VUs, 10m`) `0.00%` errors.
