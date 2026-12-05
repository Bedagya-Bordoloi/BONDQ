-- BONDQ schema v3: Three-phase Indian bond market-data infrastructure (EOD -> Intraday -> Real-Time)

-- Extend market_data_observation with EOD status and canonical bid/offer/trade/provenance columns
ALTER TABLE market_data_observation
    DROP CONSTRAINT IF EXISTS market_data_observation_quality_status_check;

ALTER TABLE market_data_observation
    ADD CONSTRAINT market_data_observation_quality_status_check
    CHECK (quality_status IN ('LIVE', 'DELAYED', 'EOD', 'STALE', 'FALLBACK', 'REJECTED', 'UNAVAILABLE'));

ALTER TABLE market_data_observation
    ADD COLUMN IF NOT EXISTS isin VARCHAR(16),
    ADD COLUMN IF NOT EXISTS market_date DATE,
    ADD COLUMN IF NOT EXISTS publication_timestamp TIMESTAMPTZ,
    ADD COLUMN IF NOT EXISTS bid_price NUMERIC(18, 8),
    ADD COLUMN IF NOT EXISTS bid_yield NUMERIC(18, 10),
    ADD COLUMN IF NOT EXISTS offer_price NUMERIC(18, 8),
    ADD COLUMN IF NOT EXISTS offer_yield NUMERIC(18, 10),
    ADD COLUMN IF NOT EXISTS last_traded_price NUMERIC(18, 8),
    ADD COLUMN IF NOT EXISTS last_traded_yield NUMERIC(18, 10),
    ADD COLUMN IF NOT EXISTS traded_value_cr NUMERIC(18, 4),
    ADD COLUMN IF NOT EXISTS num_trades INTEGER,
    ADD COLUMN IF NOT EXISTS data_frequency VARCHAR(16) NOT NULL DEFAULT 'EOD',
    ADD COLUMN IF NOT EXISTS source_file TEXT,
    ADD COLUMN IF NOT EXISTS raw_record_hash CHAR(64);

CREATE INDEX IF NOT EXISTS mdo_isin_date_idx ON market_data_observation (isin, market_date DESC);
CREATE INDEX IF NOT EXISTS mdo_provider_date_idx ON market_data_observation (provider, market_date DESC);

CREATE TABLE IF NOT EXISTS market_data_provider (
    provider_id         VARCHAR(64) PRIMARY KEY,
    display_name        TEXT        NOT NULL,
    delivery_mode       VARCHAR(16) NOT NULL CHECK (delivery_mode IN ('EOD', 'INTRADAY', 'REALTIME')),
    enabled             BOOLEAN     NOT NULL DEFAULT true,
    circuit_state       VARCHAR(16) NOT NULL DEFAULT 'CLOSED',
    last_success_at     TIMESTAMPTZ,
    last_failure_at     TIMESTAMPTZ,
    last_error          TEXT,
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE IF NOT EXISTS market_data_raw_file (
    file_id             UUID        PRIMARY KEY,
    provider_id         VARCHAR(64) NOT NULL,
    filename            TEXT        NOT NULL,
    file_hash           CHAR(64)    NOT NULL,
    market_date         DATE,
    record_count        INTEGER     NOT NULL DEFAULT 0,
    ingested_at         TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (provider_id, file_hash)
);

CREATE TABLE IF NOT EXISTS market_data_ingestion_run (
    run_id              UUID        PRIMARY KEY,
    provider_id         VARCHAR(64) NOT NULL,
    delivery_mode       VARCHAR(16) NOT NULL,
    started_at          TIMESTAMPTZ NOT NULL,
    completed_at        TIMESTAMPTZ,
    status              VARCHAR(24) NOT NULL CHECK (status IN ('RUNNING', 'SUCCESS', 'PARTIAL', 'FAILED', 'UNAVAILABLE')),
    records_downloaded  INTEGER     NOT NULL DEFAULT 0,
    records_parsed      INTEGER     NOT NULL DEFAULT 0,
    records_accepted    INTEGER     NOT NULL DEFAULT 0,
    records_rejected    INTEGER     NOT NULL DEFAULT 0,
    records_duplicated  INTEGER     NOT NULL DEFAULT 0,
    records_quarantined INTEGER     NOT NULL DEFAULT 0,
    error_details       TEXT
);

CREATE TABLE IF NOT EXISTS market_data_quality_event (
    event_id            UUID        PRIMARY KEY,
    run_id              UUID        REFERENCES market_data_ingestion_run (run_id) ON DELETE SET NULL,
    provider_id         VARCHAR(64) NOT NULL,
    isin                VARCHAR(16),
    instrument_id       VARCHAR(64),
    severity            VARCHAR(16) NOT NULL CHECK (severity IN ('INFO', 'WARNING', 'QUARANTINED', 'REJECTED')),
    rule_code           VARCHAR(64) NOT NULL,
    detail              TEXT        NOT NULL,
    raw_payload         TEXT,
    created_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS mdqe_run_idx ON market_data_quality_event (run_id);

CREATE TABLE IF NOT EXISTS market_instrument (
    isin                VARCHAR(16) PRIMARY KEY,
    sectype             VARCHAR(16),
    security_code       VARCHAR(64),
    issue_name          TEXT,
    issue_desc          TEXT        NOT NULL,
    issuer              TEXT,
    issuer_category     VARCHAR(32),
    instrument_class    VARCHAR(32),
    coupon_rate         NUMERIC(12, 8),
    coupon_frequency    INTEGER,
    issue_date          DATE,
    maturity_date       DATE,
    face_value          NUMERIC(18, 4) NOT NULL DEFAULT 100.0,
    credit_rating       VARCHAR(64),
    rating_agency       VARCHAR(32),
    currency            VARCHAR(8)  NOT NULL DEFAULT 'INR',
    listing_status      VARCHAR(32),
    last_traded_date    DATE,
    last_traded_price   NUMERIC(18, 8),
    source_provider     VARCHAR(64) NOT NULL,
    updated_at          TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE INDEX IF NOT EXISTS mi_sec_idx ON market_instrument (sectype, security_code, issue_name);
