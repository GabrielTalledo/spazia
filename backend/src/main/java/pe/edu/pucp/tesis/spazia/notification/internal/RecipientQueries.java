package pe.edu.pucp.tesis.spazia.notification.internal;

import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Resolución de destinatarios (FE-108, FE-32, RF-13): reglas por rol o persona, espacio, severidad y canal, y titulares de reservas
 * liberadas por un cierre. Lecturas de solo consulta sobre {@code recipient_rule}, {@code app_user}, {@code space_assignment} y
 * {@code reservation}, que no exponen todavía una consulta pública (mismo criterio que {@code devices.NodeStore}); deuda declarada en
 * SPEC-016 §5 para moverlas a interfaces de {@code alerting}, {@code identity} y {@code booking}.
 */
@Component
class RecipientQueries {

    /** Regla vigente que aplica a una alerta. */
    record Rule(UUID ruleId, String role, UUID userId, String channel, boolean quietEnabled, LocalTime quietStart, LocalTime quietEnd) {
    }

    private final JdbcClient jdbc;

    RecipientQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Reglas activas del espacio y la etapa cuya severidad mínima no supera la de la alerta. */
    List<Rule> rules(UUID spaceId, String stage, String severity) {
        return jdbc.sql("""
                SELECT recipient_rule_id, target_role, target_user_id, channel, quiet_enabled, quiet_start, quiet_end
                  FROM recipient_rule
                 WHERE space_id = :space AND stage = :stage AND enabled
                   AND array_position(ARRAY['low','medium','high'], min_severity) <= array_position(ARRAY['low','medium','high'], :sev)
                 ORDER BY created_at, recipient_rule_id
                """).param("space", spaceId).param("stage", stage).param("sev", severity)
                .query((rs, n) -> new Rule(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, UUID.class), rs.getString(4),
                        rs.getBoolean(5), rs.getObject(6, LocalTime.class), rs.getObject(7, LocalTime.class)))
                .list();
    }

    /**
     * Personas activas que cubre una regla: la persona indicada si aún tiene el rol (y el espacio, si es operador), o todas las del rol;
     * {@code admin} tiene alcance global y {@code operator} el de su asignación.
     */
    List<UUID> members(UUID spaceId, Rule rule) {
        return jdbc.sql("""
                SELECT u.app_user_id FROM app_user u
                 WHERE u.status = 'active' AND u.role = :role
                   AND (CAST(:person AS uuid) IS NULL OR u.app_user_id = CAST(:person AS uuid))
                   AND (u.role = 'admin' OR EXISTS (SELECT 1 FROM space_assignment sa
                                                     WHERE sa.app_user_id = u.app_user_id AND sa.space_id = :space))
                 ORDER BY u.app_user_id
                """).param("role", rule.role()).param("person", rule.userId()).param("space", spaceId)
                .query(UUID.class).list();
    }

    /** Titulares distintos de las reservas liberadas por un cierre (NE-03, FE-09). */
    List<UUID> reservationHolders(UUID spaceId, List<UUID> reservationIds) {
        if (reservationIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                SELECT DISTINCT r.app_user_id FROM reservation r JOIN app_user u ON u.app_user_id = r.app_user_id
                 WHERE r.space_id = :space AND r.reservation_id IN (:ids) AND u.status = 'active'
                 ORDER BY 1
                """).param("space", spaceId).param("ids", reservationIds).query(UUID.class).list();
    }

    /** Administradores activos y operadores asignados al espacio, que reciben los reportes listos (F-05). */
    List<UUID> reportRecipients(UUID spaceId) {
        return jdbc.sql("""
                SELECT u.app_user_id FROM app_user u
                 WHERE u.status = 'active' AND (u.role = 'admin' OR (u.role = 'operator' AND EXISTS (
                       SELECT 1 FROM space_assignment sa WHERE sa.app_user_id = u.app_user_id AND sa.space_id = :space)))
                 ORDER BY u.app_user_id
                """).param("space", spaceId).query(UUID.class).list();
    }

    /** Dirección de correo de una persona activa. */
    Optional<String> email(UUID userId) {
        return jdbc.sql("SELECT email FROM app_user WHERE app_user_id = ? AND status = 'active'").param(userId).query(String.class)
                .optional();
    }
}
