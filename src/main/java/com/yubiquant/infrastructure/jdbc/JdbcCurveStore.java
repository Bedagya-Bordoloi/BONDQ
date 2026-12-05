package com.yubiquant.infrastructure.jdbc;

import com.yubiquant.application.CurveStore;
import com.yubiquant.engine.curve.CurvePoint;
import com.yubiquant.engine.curve.CurveSnapshot;
import com.yubiquant.engine.curve.CurveStatus;
import com.yubiquant.engine.pricing.Compounding;
import org.springframework.context.annotation.Profile;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

import java.sql.Date;
import java.util.List;
import java.util.Optional;

@Component
@Profile("postgres")
public class JdbcCurveStore implements CurveStore {
    private final JdbcTemplate jdbc;
    private final TransactionTemplate tx;

    public JdbcCurveStore(JdbcTemplate jdbc, TransactionTemplate tx) {
        this.jdbc = jdbc;
        this.tx = tx;
    }

    @Override
    public CurveSnapshot saveIfAbsent(CurveSnapshot s) {
        return tx.execute(status -> {
            int inserted = jdbc.update("""
                    INSERT INTO curve_snapshot (version_id, as_of, source, compounding, checksum, status, status_reason)
                    VALUES (?, ?, ?, ?, ?, ?, ?) ON CONFLICT (version_id) DO NOTHING""",
                    s.versionId(), Date.valueOf(s.asOf()), s.source(), s.compounding().name(), s.checksum(), s.status().name(),
                    s.statusReason());
            if (inserted == 1) {
                for (CurvePoint p : s.points()) {
                    jdbc.update("INSERT INTO curve_point (version_id, tenor_days, zero_rate) VALUES (?, ?, ?)",
                            s.versionId(), p.tenorDays(), p.zeroRate());
                }
                return s;
            }
            return find(s.versionId()).orElseThrow();
        });
    }

    @Override
    public Optional<CurveSnapshot> find(String versionId) {
        List<CurvePoint> points = jdbc.query("SELECT tenor_days, zero_rate FROM curve_point WHERE version_id = ? ORDER BY tenor_days",
                (rs, i) -> new CurvePoint(rs.getInt(1), rs.getDouble(2)), versionId);
        return jdbc.query("SELECT * FROM curve_snapshot WHERE version_id = ?", (rs, i) -> new CurveSnapshot(
                rs.getString("version_id"), rs.getDate("as_of").toLocalDate(), rs.getString("source"), points,
                Compounding.valueOf(rs.getString("compounding")), rs.getString("checksum"),
                CurveStatus.valueOf(rs.getString("status")), rs.getString("status_reason")), versionId).stream().findFirst();
    }
}
