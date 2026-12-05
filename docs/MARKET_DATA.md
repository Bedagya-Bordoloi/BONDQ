# Market Data Pipeline (NSE EOD)

## 1. Verified Historical NSE Datasets (`datasets/nse/`)

| File | Format | Date | Records | Role |
|---|---|---|---:|---|
| `wdmlist_04122026.zip` | ZIP (`wdmlist_04122026.csv`) | `2026-12-04` | 10,629 | WDM instrument master + last traded prices |
| `dly03122026.zip` | ZIP (`trd0312_sett.csv`) | `2026-12-03` | 36 | WDM daily trades |
| `dly04122026.zip` | ZIP (`trd0412_sett.csv`) | `2026-12-04` | 28 | WDM daily trades |
| `Corporate_bond_report_03-Dec-2026.csv` | CSV (NTRP 25-col) | `2026-12-03` | 3,705 | Corporate bond security master snapshot |
| `Corporate_bond_report_04-Dec-2026.csv` | CSV (NTRP 25-col) | `2026-12-04` | 3,696 | Corporate bond security master snapshot |
| `cbm_trd20261203.csv` | CSV (8-col) | `2026-12-03` | 788 | Corporate bond daily trades (Rs. Lacs -> Rs. Cr) |
| `cbm_trd20261204.csv` | CSV (8-col) | `2026-12-04` | 742 | Corporate bond daily trades (Rs. Lacs -> Rs. Cr) |

## 2. Parsing, Validation, Provenance & Reconciliation

- **Parsers**: `NseWdmZipParser` (WDM ZIPs) and `NseCorporateBondCsvParser` (skips 5-row NSE preamble, trims trailing spaces on `cbm_trd*` ISINs, converts Rs. Lacs to Rs. Crores).
- **Idempotency & Provenance**: `CanonicalMarketDataService` enforces file-level SHA-256 deduplication (`market_data_raw_file`) and observation-level deduplication (`market_data_observation`). Every observation preserves `providerId`, `deliveryMode` (`EOD`), `marketDate`, `ingestionTimestamp`, and `qualityStatus` (`EOD`, never `LIVE`).
- **Historical Versioning & Reconciliation (Flyway `V4`)**: `market_instrument_history` retains per-date snapshots; `market_data_reconciliation` records the `2026-12-03 -> 2026-12-04` corporate master diff (`+18` added, `-27` removed, `13` changed).
- **Automation (`AutomatedIngestionOrchestrator`)**: Indian market holiday calendar, HTTP `Content-Type` HTML-block rejection, ZIP/CSV integrity checks, exponential backoff retry, and date-range backfill (`/api/v1/market-data/ingestion/status`, `/backfill`).

## 3. Scope & Limitations

- All NSE datasets are historical EOD files; BONDQ does not connect to a live exchange feed.
- Unconnected external providers (RBI DBIE, CCIL, Intraday, Real-Time streaming) were removed from the active runtime architecture.
