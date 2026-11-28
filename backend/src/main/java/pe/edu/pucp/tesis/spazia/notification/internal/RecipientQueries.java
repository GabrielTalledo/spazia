package pe.edu.pucp.tesis.spazia.notification.internal;

import java.time.LocalTime;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.booking.ReservationLookup;

/**
 * Resolución de destinatarios (FE-108, FE-32, RF-13): reglas por rol o persona, espacio, severidad y canal, y titulares de reservas
 * liberadas por un cierre. Las reservas se leen por {@code booking.ReservationLookup} (SPEC-021 §2.2); {@code recipient_rule},
 * {@code app_user} y {@code space_assignment} aún se leen en solo consulta (mismo criterio que {@code devices.NodeStore}), deuda
 * declarada en SPEC-016 §5 para moverlas a interfaces de {@code alerting} e {@code identity}.
 */
@Component
class RecipientQueries {

    /** Regla vigente que aplica a una alerta. */
    record Rule(UUID ruleId, String role, UUID userId, String channel, boolean quietEnabled, LocalTime quietStart, LocalTime quietEnd) {
    }

    private final JdbcClient jdbc;
    private final ReservationLookup reservations;

    RecipientQueries(JdbcClient jdbc, ReservationLookup reservations) {
        this.jdbc = jdbc;
        this.reservations = reservations;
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

    /** Titulares activos distintos de las reservas liberadas por un cierre (NE-03, FE-09); la lectura de reservas es de booking. */
    List<UUID> reservationHolders(UUID spaceId, List<UUID> reservationIds) {
        return reservations.holdersOf(spaceId, reservationIds).stream().filter(u -> email(u).isPresent()).toList();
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

    /** Administradores activos, únicos que gestionan los webhooks de un espacio (SPEC-022 R6, R8). */
    List<UUID> activeAdmins() {
        return jdbc.sql("SELECT app_user_id FROM app_user WHERE status = 'active' AND role = 'admin' ORDER BY app_user_id")
                .query(UUID.class).list();
    }

    /** Dirección de correo de una persona activa. */
    Optional<String> email(UUID userId) {
        return jdbc.sql("SELECT email FROM app_user WHERE app_user_id = ? AND status = 'active'").param(userId).query(String.class)
                .optional();
    }

    /** Nombre visible del espacio; los correos nunca muestran su identificador. */
    String spaceName(UUID spaceId) {
        return jdbc.sql("SELECT name FROM space WHERE space_id = ?").param(spaceId).query(String.class).optional().orElse("Espacio");
    }
}
