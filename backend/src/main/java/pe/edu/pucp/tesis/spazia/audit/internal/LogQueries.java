package pe.edu.pucp.tesis.spazia.audit.internal;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.Cursor;

/**
 * Consultas de solo lectura de {@code audit_log} y {@code app_log} (FE-91, FE-112, AP-17): filtros opcionales, orden por fecha
 * descendente con cursor {@code (ts, id)} y una fila extra para saber si hay otra página. Solo se compone SQL con fragmentos fijos;
 * todo valor del usuario va como parámetro.
 */
@Component
class LogQueries {

    /** Filtros de auditoría; {@code null} significa sin filtro. */
    record AuditFilter(UUID spaceId, UUID actorId, String action, Instant from, Instant to) {
    }

    /** Filtros de registros; {@code spaces} acota al operador ({@code null} = sin acotar, solo admin). */
    record AppLogFilter(UUID spaceId, List<UUID> spaces, UUID correlationId, UUID msgId, String level, Instant from, Instant to) {
    }

    /** Página de resultados: {@code nextCursor} es nulo en la última. */
    record Page(List<Map<String, Object>> items, String nextCursor) {
    }

    private interface RowMap {
        Map<String, Object> map(ResultSet rs) throws SQLException;
    }

    private record Row(Instant ts, UUID id, Map<String, Object> view) {
    }

    private final JdbcClient jdbc;

    LogQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Page audit(AuditFilter f, Cursor cursor, int limit) {
        Where w = new Where();
        w.add("space_id = :space", "space", f.spaceId());
        w.add("actor_id = :actor", "actor", f.actorId());
        w.add("action = :action", "action", f.action());
        w.add("ts >= :from", "from", offset(f.from()));
        w.add("ts <= :to", "to", offset(f.to()));
        w.cursor("audit_log_id", cursor);
        List<Row> rows = run("""
                SELECT ts, audit_log_id, actor_id, action, entity_type, entity_id, space_id, correlation_id, detail->>'reason' AS reason
                  FROM audit_log
                """, w, "audit_log_id", limit, rs -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("audit_log_id", rs.getObject("audit_log_id", UUID.class));
            m.put("actor_id", rs.getObject("actor_id", UUID.class));
            m.put("action", rs.getString("action"));
            m.put("target_kind", rs.getString("entity_type"));
            m.put("target_id", rs.getObject("entity_id") == null ? null : rs.getObject("entity_id").toString());
            m.put("space_id", rs.getObject("space_id", UUID.class));
            m.put("reason", rs.getString("reason"));
            m.put("ts", rs.getObject("ts", OffsetDateTime.class));
            if (rs.getObject("correlation_id") != null) {
                m.put("correlation_id", rs.getObject("correlation_id").toString());
            }
            return m;
        });
        return page(rows, limit);
    }

    Page appLogs(AppLogFilter f, Cursor cursor, int limit) {
        Where w = new Where();
        w.add("context->>'space_id' = :space", "space", f.spaceId() == null ? null : f.spaceId().toString());
        if (f.spaces() != null) {
            w.add("context->>'space_id' = ANY (:spaces)", "spaces", f.spaces().stream().map(UUID::toString).toArray(String[]::new));
        }
        w.add("correlation_id = :corr", "corr", f.correlationId());
        w.add("msg_id = :msg", "msg", f.msgId());
        w.add("level = :level", "level", f.level());
        w.add("ts >= :from", "from", offset(f.from()));
        w.add("ts <= :to", "to", offset(f.to()));
        w.cursor("app_log_id", cursor);
        List<Row> rows = run("""
                SELECT ts, app_log_id, level, module, message, correlation_id, msg_id, traceparent, context->>'space_id' AS space_id
                  FROM app_log
                """, w, "app_log_id", limit, rs -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("app_log_id", rs.getObject("app_log_id", UUID.class));
            m.put("ts", rs.getObject("ts", OffsetDateTime.class));
            m.put("level", rs.getString("level"));
            m.put("module", rs.getString("module"));
            m.put("message", rs.getString("message"));
            m.put("correlation_id", rs.getObject("correlation_id", UUID.class));
            m.put("msg_id", rs.getObject("msg_id", UUID.class));
            m.put("traceparent", rs.getString("traceparent"));
            String sp = rs.getString("space_id");
            m.put("space_id", sp == null ? null : UUID.fromString(sp));
            return m;
        });
        return page(rows, limit);
    }

    private List<Row> run(String select, Where w, String idColumn, int limit, RowMap mapper) {
        JdbcClient.StatementSpec spec = jdbc.sql(select + w.sql() + " ORDER BY ts DESC, " + idColumn + " DESC LIMIT " + (limit + 1));
        for (Map.Entry<String, Object> p : w.params().entrySet()) {
            spec = spec.param(p.getKey(), p.getValue());
        }
        return spec.query((rs, i) -> new Row(rs.getObject("ts", OffsetDateTime.class).toInstant(), rs.getObject(idColumn, UUID.class),
                mapper.map(rs))).list();
    }

    private static Page page(List<Row> rows, int limit) {
        boolean more = rows.size() > limit;
        List<Row> kept = more ? rows.subList(0, limit) : rows;
        String next = more ? new Cursor(kept.get(limit - 1).ts(), kept.get(limit - 1).id()).encode() : null;
        return new Page(kept.stream().map(Row::view).toList(), next);
    }

    private static OffsetDateTime offset(Instant t) {
        return t == null ? null : OffsetDateTime.ofInstant(t, ZoneOffset.UTC);
    }

    /** Acumula condiciones fijas y sus parámetros con nombre. */
    private static final class Where {
        private final List<String> conditions = new ArrayList<>();
        private final Map<String, Object> params = new LinkedHashMap<>();

        void add(String condition, String name, Object value) {
            if (value != null) {
                conditions.add(condition);
                params.put(name, value);
            }
        }

        void cursor(String idColumn, Cursor c) {
            if (c != null) {
                conditions.add("(ts, " + idColumn + ") < (:cts, :cid)");
                params.put("cts", OffsetDateTime.ofInstant(c.ts(), ZoneOffset.UTC));
                params.put("cid", c.id());
            }
        }

        String sql() {
            return conditions.isEmpty() ? "" : " WHERE " + String.join(" AND ", conditions);
        }

        Map<String, Object> params() {
            return params;
        }
    }
}
