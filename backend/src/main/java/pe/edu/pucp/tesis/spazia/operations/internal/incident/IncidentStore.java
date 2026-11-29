package pe.edu.pucp.tesis.spazia.operations.internal.incident;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Collectors;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.Cursor;

/** Acceso a {@code incident} (FE-20): por espacio (SD-07) o por quien la reportó, nunca sin uno de los dos filtros. */
@Component
class IncidentStore {

    record Incident(UUID id, UUID spaceId, UUID reporterId, String category, String description, String status, String note,
                    Instant createdAt, Instant updatedAt) {
    }

    /** Tarea enlazada que muestra la ficha del personal. */
    record Link(UUID incidentId, UUID workItemId, String title, String status) {
    }

    static final int PAGE = 50;

    private final JdbcClient jdbc;

    IncidentStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    boolean activeSpace(UUID spaceId) {
        return jdbc.sql("SELECT EXISTS (SELECT 1 FROM space WHERE space_id = ? AND status = 'active')").param(spaceId)
                .query(Boolean.class).single();
    }

    /** Bloquea los reportes de la persona hasta el fin de la transacción y cuenta los de hoy. */
    int countSince(UUID reporterId, Instant since) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtext(?))").param("incident:" + reporterId).query((rs, n) -> 0).single();
        return jdbc.sql("SELECT count(*) FROM incident WHERE reporter_id = ? AND created_at >= ?")
                .params(reporterId, since.atOffset(ZoneOffset.UTC)).query(Integer.class).single();
    }

    void insert(Incident i) {
        jdbc.sql("""
                INSERT INTO incident (incident_id, space_id, reporter_id, category, description, status, created_at, updated_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?)
                """).params(i.id(), i.spaceId(), i.reporterId(), i.category(), i.description(), i.status(),
                        i.createdAt().atOffset(ZoneOffset.UTC), i.updatedAt().atOffset(ZoneOffset.UTC)).update();
    }

    Optional<Incident> find(UUID spaceId, UUID id) {
        return jdbc.sql("SELECT * FROM incident WHERE space_id = ? AND incident_id = ?").params(spaceId, id)
                .query(IncidentStore::incident).optional();
    }

    Optional<Incident> lock(UUID spaceId, UUID id) {
        return jdbc.sql("SELECT * FROM incident WHERE space_id = ? AND incident_id = ? FOR UPDATE").params(spaceId, id)
                .query(IncidentStore::incident).optional();
    }

    void update(UUID spaceId, UUID id, String status, String note, Instant now) {
        OffsetDateTime at = now.atOffset(ZoneOffset.UTC);
        jdbc.sql("""
                UPDATE incident SET status = :status, resolution_note = :note, updated_at = :at,
                       closed_at = CASE WHEN :status IN ('resolved', 'dismissed') THEN CAST(:at AS timestamptz) END
                 WHERE space_id = :space AND incident_id = :id
                """).param("status", status).param("note", note).param("at", at).param("space", spaceId).param("id", id).update();
    }

    /** Página de más reciente a más antigua; {@code column} es {@code space_id} o {@code reporter_id}. */
    List<Incident> list(String column, UUID owner, String status, String category, Cursor after) {
        StringBuilder sql = new StringBuilder("SELECT * FROM incident WHERE " + column + " = :owner");
        if (status != null) {
            sql.append(" AND status = :status");
        }
        if (category != null) {
            sql.append(" AND category = :category");
        }
        if (after != null) {
            sql.append(" AND (created_at, incident_id) < (:ts, :after)");
        }
        sql.append(" ORDER BY created_at DESC, incident_id DESC LIMIT ").append(PAGE);
        JdbcClient.StatementSpec spec = jdbc.sql(sql.toString()).param("owner", owner);
        if (status != null) {
            spec = spec.param("status", status);
        }
        if (category != null) {
            spec = spec.param("category", category);
        }
        if (after != null) {
            spec = spec.param("ts", after.ts().atOffset(ZoneOffset.UTC)).param("after", after.id());
        }
        return spec.query(IncidentStore::incident).list();
    }

    /** La tarea más reciente de cada incidencia. */
    Map<UUID, Link> links(List<UUID> incidentIds) {
        if (incidentIds.isEmpty()) {
            return Map.of();
        }
        return jdbc.sql("""
                SELECT DISTINCT ON (incident_id) incident_id, work_item_id, title, status FROM work_item
                 WHERE incident_id IN (:ids) ORDER BY incident_id, created_at DESC
                """).param("ids", incidentIds).query((rs, n) -> new Link(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                        rs.getString(3), rs.getString(4))).list().stream().collect(Collectors.toMap(Link::incidentId, link -> link));
    }

    private static Incident incident(ResultSet rs, int row) throws SQLException {
        return new Incident(rs.getObject("incident_id", UUID.class), rs.getObject("space_id", UUID.class),
                rs.getObject("reporter_id", UUID.class), rs.getString("category"), rs.getString("description"), rs.getString("status"),
                rs.getString("resolution_note"), rs.getObject("created_at", OffsetDateTime.class).toInstant(),
                rs.getObject("updated_at", OffsetDateTime.class).toInstant());
    }
}
