# NSE Historical EOD Datasets (`datasets/nse/`)

Raw NSE India exchange reports are **not redistributed** in the public Git repository in accordance with NSE India website Terms of Use.

To run the NSE market-data integration tests (`ThreePhaseMarketDataTest`, `FinancialAccuracyAuditTest`, `YieldCurveIntegrationTest`, `AutomatedIngestionTest`) locally, download the official NSE WDM and Corporate Bond EOD reports from `nseindia.com` into this directory:

| Expected Filename | Size (bytes) | Verified SHA-256 |
|---|---:|---|
| `wdmlist_04122026.zip` | 252,372 | `42b464c7da3e271753c4871743ab39ae71a62da01341af74069a11a8` |
| `dly03122026.zip` | 107,868 | `1daa1d7d12bb3e321341c6920c20c92ddff25af68d25ac23eefba35df40f541f` |
| `dly04122026.zip` | 107,318 | `4ac53e5cedaec3aa5389abac2b74871743ab39ae71a62da01341af74069a11a8` |
| `Corporate_bond_report_03-Dec-2026.csv` | 633,685 | `32484b708d74649f60608353c4c5f408b97f54fa0e3fe7a811b1df8c8b03e5ce` |
| `Corporate_bond_report_04-Dec-2026.csv` | 632,321 | `6fa2ccfd2881480d21953f06545d7643bc550255868f6b6e2bde51cf1b5e9b4a` |
| `cbm_trd20261203.csv` | 55,130 | `6b2ed1517962148858bad945698e216568a3d266968b671894222c0a727f38e8` |
| `cbm_trd20261204.csv` | 51,793 | `e042a3f88f9cb5fccf13cff9b42dacf0917f8ef3b111cfe79accff39c4cf687a` |

*(Note: The credential-free offline demo `EvaluationRunner` uses bundled synthetic/QuantLib fixtures and does **not** require files in `datasets/nse/`.)*
