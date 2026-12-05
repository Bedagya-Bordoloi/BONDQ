-- Flyway V4: Historical Instrument Master Snapshots & Date-to-Date Reconciliation

CREATE TABLE IF NOT EXISTS market_instrument_history (
    history_id UUID PRIMARY KEY,
    isin VARCHAR(20) NOT NULL,
    snapshot_date DATE NOT NULL,
    provider_id VARCHAR(64) NOT NULL,
    credit_rating VARCHAR(32),
    status VARCHAR(32),
    last_traded_date DATE,
    last_traded_price NUMERIC(18, 6),
    source_file VARCHAR(255),
    recorded_at TIMESTAMPTZ NOT NULL,
    CONSTRAINT uq_instrument_history_date UNIQUE (isin, snapshot_date, provider_id)
);

CREATE INDEX IF NOT EXISTS idx_inst_history_isin ON market_instrument_history (isin, snapshot_date DESC);

CREATE TABLE IF NOT EXISTS market_data_reconciliation (
    reconciliation_id UUID PRIMARY KEY,
    provider_id VARCHAR(64) NOT NULL,
    from_date DATE NOT NULL,
    to_date DATE NOT NULL,
    from_count INT NOT NULL,
    to_count INT NOT NULL,
    added_count INT NOT NULL,
    removed_count INT NOT NULL,
    changed_count INT NOT NULL,
    unchanged_count INT NOT NULL,
    trade_isins_missing_from_master INT NOT NULL DEFAULT 0,
    details_json TEXT,
    created_at TIMESTAMPTZ NOT NULL
);

CREATE INDEX IF NOT EXISTS idx_reconciliation_dates ON market_data_reconciliation (to_date DESC, created_at DESC);
