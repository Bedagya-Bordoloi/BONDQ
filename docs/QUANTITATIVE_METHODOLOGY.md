# Quantitative Methodology

## 1. Bond Present Value & Clean/Dirty Price

For a bond with future cashflows $CF_i$ at discount times $t_i$ (computed in the instrument's day-count convention) and yield $y$:

$$P_{\mathrm{dirty}} = \sum_{i=1}^{n} CF_i \cdot DF(t_i, y)$$

Under periodic compounding at frequency $m \in \{1, 2, 4, 12\}$:

$$DF(t_i, y) = \left(1 + \frac{y}{m}\right)^{-m t_i}$$

Dirty and clean prices are reconciled in `BigDecimal` (`PRICE_SCALE = 8`, `ACCRUED_SCALE = 8`):

$$P_{\mathrm{dirty}} = P_{\mathrm{clean}} + AI, \qquad AI = F \cdot c \cdot \alpha$$

where $F$ is face value, $c$ is annual coupon rate, and $\alpha$ is the accrual year-fraction (`ACT/360`, `ACT/365F`, `ACT/ACT ICMA`, `ACT/ACT ISDA`, `30/360 US`, or `30E/360`).

## 2. Yield-to-Maturity Solver

`YieldSolver` (`BracketedNewtonSolver`) solves $P_{\mathrm{dirty}}(y) - P_{\mathrm{target}} = 0$ using analytic derivatives (`PriceFromYield.derivative`) inside a safeguarded bracket. Invalid schedules, non-finite inputs, or matured instruments throw typed `EngineException` errors rather than returning misleading yields.

## 3. Duration & Convexity

$$D_M = \frac{\sum_i t_i \, PV(CF_i)}{P_{\mathrm{dirty}}}, \qquad D_{\mathrm{mod}} = \frac{D_M}{1 + y/m}$$

Convexity is computed from the exact second derivative of the periodic discount factor (`PriceFromYield.secondDerivative` / $P_{\mathrm{dirty}}$), matching finite-difference Taylor approximations.

## 4. Yield Curve & Corporate Spreads

`GsecYieldCurveBuilder` filters genuine NSE WDM `GS` observations with `marketDate <= asOfDate` (anti-lookahead), plausibility bounds (`4.5%`–`12.0%`), and `I11` non-increasing discount factor checks ($z_i t_i \ge z_{i-1} t_{i-1}$). Semi-annual G-Sec YTMs are converted to continuous zero-equivalents $z_c = 2\ln(1 + y_{sa}/2)$ and interpolated via `LinearZeroInterpolator`.

## 5. Price Elasticity & Clearing Equilibrium (Scenario-Based)

$$\epsilon = -\frac{dQ}{dP}\frac{P}{Q}, \qquad Q(P) = Q_0 \left(\frac{P}{P_0}\right)^{-\varepsilon}$$

- **Calibration Disclosure**: Because NSE EOD datasets contain executed trade volumes rather than order-book demand/supply schedules, `ElasticityEstimator` (`ln Q = a - e ln P` OLS) and `ElasticityFit.scenario(P0, Q0, e)` are classified as **scenario-based**, not empirically calibrated.
- **Clearing Solver (`ClearingPriceSolver`)**:
  - `solve(fit, supply, minSize)` maximizes proceeds $R(P) = P \min(S, D(P))$ on $[P^*, P_{\max}]$ via bounded golden-section search.
  - `solveEquilibrium(fit, supplyFn, pMin, pMax)` solves $Z(P^*) = D(P^*) - S(P^*) = 0$ via a 64-interval grid scan + bracketed bisection (`1e-12` relative tolerance), detecting `BOUNDARY`, `TANGENTIAL_ROOT`, `multipleRootsDetected`, `DISCONTINUOUS_SUPPLY_NO_ROOT`, and `NO_EQUILIBRIUM_*`.
