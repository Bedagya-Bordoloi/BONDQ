-- BONDQ schema v1. Valuations are append-only: a trigger rejects UPDATE and DELETE.

CREATE TABLE bond_terms (
    terms_hash      CHAR(64)    PRIMARY KEY,
    canonical       TEXT        NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE curve_snapshot (
    version_id      VARCHAR(64) PRIMARY KEY,
    as_of           DATE        NOT NULL,
    source          TEXT        NOT NULL,
    compounding     VARCHAR(16) NOT NULL,
    checksum        CHAR(64)    NOT NULL UNIQUE,
    status          VARCHAR(16) NOT NULL CHECK (status IN ('ACTIVE', 'REJECTED')),
    status_reason   TEXT        NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now()
);

CREATE TABLE curve_point (
    version_id      VARCHAR(64)      NOT NULL REFERENCES curve_snapshot (version_id),
    tenor_days      INTEGER          NOT NULL CHECK (tenor_days > 0),
    zero_rate       DOUBLE PRECISION NOT NULL,
    PRIMARY KEY (version_id, tenor_days)
);

CREATE TABLE valuation (
    id                      UUID        PRIMARY KEY,
    created_at              TIMESTAMPTZ NOT NULL,
    engine_version          VARCHAR(32) NOT NULL,
    kind                    VARCHAR(32) NOT NULL,
    terms_hash              CHAR(64)    NOT NULL,
    curve_version_id        VARCHAR(64) NULL REFERENCES curve_snapshot (version_id),
    settlement_date         DATE        NOT NULL,
    input_canonical_json    TEXT        NOT NULL,
    input_hash              CHAR(64)    NOT NULL,
    output_canonical_json   TEXT        NOT NULL,
    output_hash             CHAR(64)    NOT NULL,
    trace_json              TEXT        NOT NULL
);

CREATE INDEX valuation_terms_hash_idx ON valuation (terms_hash);

CREATE FUNCTION valuation_append_only() RETURNS trigger AS $$
BEGIN
    RAISE EXCEPTION 'valuation is append-only: % rejected', TG_OP;
END;
$$ LANGUAGE plpgsql;

CREATE TRIGGER valuation_no_update_delete
    BEFORE UPDATE OR DELETE ON valuation
    FOR EACH ROW EXECUTE FUNCTION valuation_append_only();

-- curve snapshots are immutable too
CREATE TRIGGER curve_snapshot_no_update_delete
    BEFORE UPDATE OR DELETE ON curve_snapshot
    FOR EACH ROW EXECUTE FUNCTION valuation_append_only();
