package pe.edu.pucp.tesis.spazia.devices.internal.health;

import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.devices.api.FleetHealth;

/**
 * Conteos de salud de la flota (FE-60, SPEC-027 R13): una sola consulta clasifica cada nodo no retirado. En línea = último mensaje
 * dentro de 3 intervalos de latido del perfil de su modo [SUPUESTO §2.1]; con alarma = alarma local del nodo sin {@code clear_display}
 * (FE-100); desactualizado = versión distinta de la última del agente aprobada; certificado por vencer = activo con 30 días o menos.
 */
@Component
class FleetHealthQuery implements FleetHealth {

    /** Ventana del aviso de vencimiento (SPEC-027 R4 y R13). */
    static final int EXPIRING_DAYS = 30;

    private final JdbcClient jdbc;
    private final Clock clock;

    FleetHealthQuery(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Conteos de un espacio; {@code spaceId} nulo agrupa los nodos sin asignación vigente. */
    record Counts(UUID spaceId, String spaceName, int total, int online, int offline, int withAlarm, int outdatedAgent,
                  int certExpiring, int quarantined, int maintenance) {

        Counts plus(Counts o) {
            return new Counts(null, null, total + o.total, online + o.online, offline + o.offline, withAlarm + o.withAlarm,
                    outdatedAgent + o.outdatedAgent, certExpiring + o.certExpiring, quarantined + o.quarantined,
                    maintenance + o.maintenance);
        }
    }

    record Report(Counts total, List<Counts> bySpace, Optional<String> latestAgentVersion, Instant computedAt) {
    }

    /** Última versión aprobada del agente (mayor contador); vacía si aún no hay ninguna. */
    Optional<String> latestAgentVersion() {
        return jdbc.sql("SELECT version FROM agent_release WHERE status = 'approved' ORDER BY counter DESC LIMIT 1")
                .query(String.class).optional();
    }

    /** Conteos por espacio (incluida la fila sin espacio, con {@code spaceId} nulo) en el instante del reloj. */
    List<Counts> bySpace() {
        Instant now = clock.instant();
        String latest = latestAgentVersion().orElse(null);
        return jdbc.sql("""
                WITH n AS (
                    SELECT n.node_id, a.space_id,
                           n.last_seen_at >= CAST(:now AS timestamptz) - make_interval(secs => 3 * p.heartbeat_interval_s) AS online,
                           EXISTS (SELECT 1 FROM command w
                                   WHERE w.node_id = n.node_id AND w.origin_kind = 'system' AND w.kind = 'display_message'
                                     AND NOT EXISTS (SELECT 1 FROM command c WHERE c.node_id = n.node_id AND c.origin_kind = 'system'
                                                     AND c.origin_id = w.origin_id AND c.kind = 'clear_display')) AS alarm,
                           CAST(:latest AS text) IS NOT NULL AND n.agent_version <> CAST(:latest AS text) AS outdated,
                           coalesce((SELECT c.not_after FROM node_certificate c WHERE c.node_id = n.node_id AND c.status = 'active'),
                                    n.cert_not_after) <= CAST(:now AS timestamptz) + make_interval(days => :days) AS expiring,
                           n.quarantine_state IS NOT NULL AS quarantined,
                           n.mode = 'maintenance' OR n.status = 'maintenance' AS maintenance
                      FROM node n
                      JOIN node_mode_profile p ON p.mode = n.mode
                      LEFT JOIN node_assignment a ON a.node_id = n.node_id AND a.valid @> CAST(:now AS timestamptz)
                     WHERE n.status <> 'retired'
                )
                SELECT n.space_id, s.name, count(*) AS total,
                       count(*) FILTER (WHERE n.online) AS online,
                       count(*) FILTER (WHERE n.alarm) AS alarm,
                       count(*) FILTER (WHERE n.outdated) AS outdated,
                       count(*) FILTER (WHERE n.expiring) AS expiring,
                       count(*) FILTER (WHERE n.quarantined) AS quarantined,
                       count(*) FILTER (WHERE n.maintenance) AS maintenance
                  FROM n LEFT JOIN space s ON s.space_id = n.space_id
                 GROUP BY n.space_id, s.name
                 ORDER BY s.name NULLS LAST, n.space_id
                """).param("now", now.atOffset(ZoneOffset.UTC)).param("latest", latest).param("days", EXPIRING_DAYS)
                .query((rs, i) -> {
                    int total = rs.getInt("total");
                    int online = rs.getInt("online");
                    return new Counts(rs.getObject("space_id", UUID.class), rs.getString("name"), total, online, total - online,
                            rs.getInt("alarm"), rs.getInt("outdated"), rs.getInt("expiring"), rs.getInt("quarantined"),
                            rs.getInt("maintenance"));
                }).list();
    }

    /** Informe completo; {@code visible} decide qué espacios cuentan (el {@code admin} ve también los nodos sin espacio). */
    Report report(java.util.function.Predicate<UUID> visible, boolean includeUnassigned) {
        List<Counts> rows = bySpace();
        Counts total = new Counts(null, null, 0, 0, 0, 0, 0, 0, 0, 0);
        for (Counts row : rows) {
            if (row.spaceId() == null ? includeUnassigned : visible.test(row.spaceId())) {
                total = total.plus(row);
            }
        }
        List<Counts> spaces = rows.stream().filter(r -> r.spaceId() != null && visible.test(r.spaceId())).toList();
        return new Report(total, spaces, latestAgentVersion(), clock.instant());
    }

    /**
     * Resumen del puerto. {@code degraded} no está en R13: se conserva y cuenta los nodos «con alarma» (alarma local del nodo,
     * FE-100, sin {@code clear_display}); los demás estados van en sus campos propios.
     */
    @Override
    public Summary summary(UUID spaceId) {
        Report report = report(s -> spaceId == null || spaceId.equals(s), spaceId == null);
        Counts c = report.total();
        // «Degradado» del puerto = con alarma local abierta (R13 «con alarma»); el resto de los estados va por separado.
        return new Summary(c.online(), c.withAlarm(), c.offline(), c.quarantined(), c.certExpiring(), report.computedAt());
    }
}
