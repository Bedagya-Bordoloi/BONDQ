-- BONDQ schema v2: Full institutional platform entities, provenance, lifecycle, credit, optimization & backtests.

CREATE TABLE IF NOT EXISTS instrument_master (
    instrument_id       VARCHAR(64) PRIMARY KEY,
    isin                VARCHAR(32),
    bond_name           TEXT        NOT NULL,
    issuer_id           VARCHAR(64) NOT NULL,
    issuer_name         TEXT        NOT NULL,
    issuer_type         VARCHAR(32) NOT NULL,
    sector              VARCHAR(64) NOT NULL,
    currency            VARCHAR(8)  NOT NULL DEFAULT 'INR',
    redemption_per_100  NUMERIC(18, 6) NOT NULL DEFAULT 100.0,
    tax_classification  VARCHAR(32) NOT NULL,
    credit_rating       VARCHAR(16) NOT NULL,
    seniority           VARCHAR(32) NOT NULL,
    listing_status      VARCHAR(32) NOT NULL,
    minimum_lot_size    NUMERIC(18, 4) NOT NULL,
    lot_increment       NUMERIC(18, 4) NOT NULL,
    liquidity_tier      VARCHAR(16) NOT NULL,
    terms_json          TEXT        NOT NULL,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS instrument_issuer_idx ON instrument_master (issuer_id);
CREATE INDEX IF NOT EXISTS instrument_rating_idx ON instrument_master (credit_rating);

-- Append-only market-data observations preserving original observation timestamps and provenance
CREATE TABLE IF NOT EXISTS market_data_observation (
    observation_id      UUID        PRIMARY KEY,
    instrument_id       VARCHAR(64) NOT NULL,
    source_id           VARCHAR(64) NOT NULL,
    provider            VARCHAR(64) NOT NULL,
    data_type           VARCHAR(32) NOT NULL,
    as_of_timestamp     TIMESTAMPTZ NOT NULL,
    ingested_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    sequence_id         BIGINT      NOT NULL,
    content_hash        CHAR(64)    NOT NULL,
    quality_status      VARCHAR(16) NOT NULL CHECK (quality_status IN ('LIVE', 'DELAYED', 'STALE', 'FALLBACK', 'REJECTED', 'UNAVAILABLE')),
    clean_price_per_100 NUMERIC(18, 8),
    yield_rate          NUMERIC(18, 10),
    credit_spread_bps   NUMERIC(18, 4),
    rating              VARCHAR(16),
    validation_issues   TEXT        NOT NULL DEFAULT '[]'
);

CREATE INDEX IF NOT EXISTS mdo_inst_asof_idx ON market_data_observation (instrument_id, as_of_timestamp DESC);

CREATE TABLE IF NOT EXISTS portfolio (
    portfolio_id        VARCHAR(64) PRIMARY KEY,
    name                TEXT        NOT NULL,
    currency            VARCHAR(8)  NOT NULL DEFAULT 'INR',
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS portfolio_holding (
    holding_id          UUID        PRIMARY KEY,
    portfolio_id        VARCHAR(64) NOT NULL REFERENCES portfolio (portfolio_id) ON DELETE CASCADE,
    instrument_id       VARCHAR(64) NOT NULL REFERENCES instrument_master (instrument_id),
    face_value          NUMERIC(20, 4) NOT NULL CHECK (face_value > 0),
    entry_yield         NUMERIC(18, 10),
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS investor_profile (
    investor_id         VARCHAR(64) PRIMARY KEY,
    profile_json        TEXT        NOT NULL,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS platform_run_audit (
    run_id              UUID        PRIMARY KEY,
    run_type            VARCHAR(32) NOT NULL CHECK (run_type IN ('LIFECYCLE', 'OPTIMIZATION', 'RECOMMENDATION', 'SCENARIO', 'BACKTEST', 'CREDIT')),
    subject_id          VARCHAR(64) NOT NULL,
    request_json        TEXT        NOT NULL,
    result_json         TEXT        NOT NULL,
    result_hash         CHAR(64)    NOT NULL,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS platform_run_type_idx ON platform_run_audit (run_type, created_at DESC);
