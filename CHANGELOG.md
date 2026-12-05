# Changelog

## 1.0.0 — BONDQ baseline and scenario-analysis revision

- Established BONDQ (Bond Quantification Engine) as the official project identity.
- Aligned Maven artifact, Spring application name, OpenAPI title, executable JAR name, dashboard branding and documentation.
- Preserved the `com.yubiquant` Java package and `yubiquant.*` configuration namespace for compatibility.
- Added full-reprice parallel discount-yield portfolio scenarios at -100, -50, -25, 0, +25, +50 and +100 bp.
- Added portfolio and holding-level market value, P&L, clean/dirty price, duration, convexity and DV01 results.
- Added `GET /v1/dashboard/scenarios` and the dashboard scenario comparison panel.
- Added unit, API, smoke and browser E2E coverage for scenario analysis.
- Rewrote the README and documented demo-data and floating-rate scenario limitations.
