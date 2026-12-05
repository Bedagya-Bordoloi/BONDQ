package com.yubiquant.infrastructure.jdbc;

import com.yubiquant.application.Valuation;
import com.yubiquant.application.ValuationKind;
import com.yubiquant.application.ValuationStore;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.stereotype.Component;

import java.sql.Date;
import java.sql.Timestamp;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

/** Postgres adapter. The table has a trigger that rejects UPDATE and DELETE (V1__init.sql). */
@Component
@Profile("postgres")
public class JdbcValuationStore implements ValuationStore {
    private static final RowMapper<Valuation> MAPPER = (rs, i) -> new Valuation(
            rs.getObject("id", UUID.class),
            rs.getTimestamp("created_at").toInstant(),
            rs.getString("engine_version"),
            ValuationKind.valueOf(rs.getString("kind")),
            rs.getString("terms_hash"),
            rs.getString("curve_version_id"),
            rs.getDate("settlement_date").toLocalDate(),
            rs.getString("input_canonical_json"),
            rs.getString("input_hash"),
            rs.getString("output_canonical_json"),
            rs.getString("output_hash"),
            rs.getString("trace_json"));

    private final JdbcTemplate jdbc;

    public JdbcValuationStore(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public void append(Valuation v) {
        jdbc.update("INSERT INTO bond_terms (terms_hash, canonical) VALUES (?, ?) ON CONFLICT (terms_hash) DO NOTHING",
                v.termsHash(), v.inputCanonicalJson());
        jdbc.update("""
                INSERT INTO valuation (id, created_at, engine_version, kind, terms_hash, curve_version_id, settlement_date,
                    input_canonical_json, input_hash, output_canonical_json, output_hash, trace_json)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?)""",
                v.id(), Timestamp.from(v.createdAt()), v.engineVersion(), v.kind().name(), v.termsHash(), v.curveVersionId(),
                Date.valueOf(v.settlementDate()), v.inputCanonicalJson(), v.inputHash(), v.outputCanonicalJson(), v.outputHash(),
                v.traceJson());
    }

    @Override
    public Optional<Valuation> findById(UUID id) {
        return jdbc.query("SELECT * FROM valuation WHERE id = ?", MAPPER, id).stream().findFirst();
    }

    @Override
    public long count() {
        Long n = jdbc.queryForObject("SELECT count(*) FROM valuation", Long.class);
        return n == null ? 0 : n;
    }

    @Override
    public List<Valuation> latest(int limit) {
        return jdbc.query("SELECT * FROM valuation ORDER BY created_at DESC LIMIT ?", MAPPER, limit);
    }
}
