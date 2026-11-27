package pe.edu.pucp.tesis.spazia.notification.internal;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.springframework.jdbc.core.simple.JdbcClient;

/**
 * Datos de las pruebas de notificaciones: espacio, personas con rol y asignación, reglas de alerta deshabilitadas (el motor no las toca),
 * alertas abiertas, reglas de destinatarios y consentimiento. Los instantes caen en un día futuro al azar para no compartir el
 * presupuesto diario con otra prueba ni con el despachador programado.
 */
final class NotificationFixture {

    static final ZoneId LIMA = ZoneId.of("America/Lima");

    private final JdbcClient jdbc;

    NotificationFixture(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    /** Un día futuro distinto en cada llamada, a la hora local indicada. */
    static Instant futureDay(int hour, int minute) {
        LocalDate day = LocalDate.of(2031, 1, 1).plusDays(ThreadLocalRandom.current().nextInt(0, 3000));
        return day.atTime(LocalTime.of(hour, minute)).atZone(LIMA).toInstant();
    }

    /** Deja fuera de la cola los correos de otras pruebas para que no consuman el presupuesto del día de esta. */
    void isolateQueue() {
        jdbc.sql("UPDATE notification SET state = 'cancelled' WHERE channel = 'email' AND state IN ('pending', 'pending_budget', 'sending')")
                .update();
    }

    UUID space() {
        UUID id = UUID.randomUUID();
        String day = "[[\"06:00\",\"22:00\"]]";
        jdbc.sql("""
                INSERT INTO space (space_id, name, slug, kind, capacity, opening_hours, color, public_data_enabled, status)
                VALUES (:s, 'Cancha', :slug, 'court', 40, CAST(:hours AS jsonb), '#112233', false, 'active')
                """).param("s", id).param("slug", id.toString().replace("-", "").substring(0, 10))
                .param("hours", "{\"mon\":%1$s,\"tue\":%1$s,\"wed\":%1$s,\"thu\":%1$s,\"fri\":%1$s,\"sat\":%1$s,\"sun\":%1$s}".formatted(day))
                .update();
        return id;
    }

    UUID person(String role, UUID... spaces) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:id, 'test', :id::text, :mail, 'Persona', '#445566', :role, 'active')
                """).param("id", id).param("mail", id + "@example.test").param("role", role).update();
        for (UUID s : spaces) {
            jdbc.sql("INSERT INTO space_assignment (app_user_id, space_id) VALUES (?, ?)").param(id).param(s).update();
        }
        return id;
    }

    void consent(UUID person, boolean granted, Instant at) {
        jdbc.sql("""
                INSERT INTO notification_consent (notification_consent_id, app_user_id, channel, granted, decided_at, notice_version)
                VALUES (?, ?, 'email', ?, ?, 'v1')
                """).param(UUID.randomUUID()).param(person).param(granted).param(NotificationStore.utc(at)).update();
    }

    /** Regla de destinatarios; {@code person} nulo = todas las personas del rol. */
    UUID recipientRule(UUID space, String stage, String minSeverity, String role, UUID person, String channel) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO recipient_rule (recipient_rule_id, space_id, stage, min_severity, target_role, channel, enabled, target_user_id)
                VALUES (?, ?, ?, ?, ?, ?, true, ?)
                """).param(id).param(space).param(stage).param(minSeverity).param(role).param(channel).param(person).update();
        return id;
    }

    /** Alerta abierta con su regla deshabilitada. */
    UUID alert(UUID space, String severity, Instant openedAt) {
        UUID rule = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO alert_rule (alert_rule_id, space_id, source, operator, hold_seconds, hysteresis, severity, enabled)
                VALUES (?, ?, 'node_silence', 'above', 0, 0, ?, false)
                """).param(rule).param(space).param(severity).update();
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO alert (alert_id, space_id, alert_rule_id, state, severity, opened_at) VALUES (?, ?, ?, 'open', ?, ?)")
                .param(id).param(space).param(rule).param(severity).param(NotificationStore.utc(openedAt)).update();
        return id;
    }

    UUID ruleOf(UUID alert) {
        return jdbc.sql("SELECT alert_rule_id FROM alert WHERE alert_id = ?").param(alert).query(UUID.class).single();
    }

    long count(UUID source, UUID person, String channel) {
        return jdbc.sql("SELECT count(*) FROM notification WHERE source_id = ? AND recipient_id = ? AND channel = ?").param(source)
                .param(person).param(channel).query(Long.class).single();
    }

    String state(UUID source, UUID person, String channel) {
        return jdbc.sql("SELECT state FROM notification WHERE source_id = ? AND recipient_id = ? AND channel = ?").param(source).param(person)
                .param(channel).query(String.class).single();
    }

    Instant nextAttempt(UUID source, UUID person) {
        return jdbc.sql("SELECT next_attempt_at FROM notification WHERE source_id = ? AND recipient_id = ? AND channel = 'email'")
                .param(source).param(person).query((rs, n) -> rs.getObject(1, java.time.OffsetDateTime.class).toInstant()).single();
    }
}
