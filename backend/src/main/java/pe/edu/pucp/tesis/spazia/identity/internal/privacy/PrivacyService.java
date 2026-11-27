package pe.edu.pucp.tesis.spazia.identity.internal.privacy;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * Derechos ARCO sobre los datos de la propia persona (RS-04, FE-94, CP-29, 03 §8): exportar todo lo que se guarda de ella y borrarlo con
 * una verificación posterior. Las tablas ajenas a identity se leen y borran por SQL porque el inventario de 03 §8 las nombra como datos
 * personales; la fila de la cuenta queda anonimizada (las reservas y la auditoría la referencian por identificador, sin dato personal).
 */
@Service
public class PrivacyService {

    /** Tablas con datos personales que deben quedar vacías para la persona: nombre → consulta de conteo. */
    static final Map<String, String> PERSONAL = Map.ofEntries(
            Map.entry("user_session", "SELECT count(*) FROM user_session WHERE app_user_id = ?"),
            Map.entry("totp_factor", "SELECT count(*) FROM totp_factor WHERE app_user_id = ?"),
            Map.entry("user_preference", "SELECT count(*) FROM user_preference WHERE app_user_id = ?"),
            Map.entry("space_assignment", "SELECT count(*) FROM space_assignment WHERE app_user_id = ?"),
            Map.entry("notification", "SELECT count(*) FROM notification WHERE recipient_id = ?"),
            Map.entry("notification_consent", "SELECT count(*) FROM notification_consent WHERE app_user_id = ?"),
            Map.entry("channel_preference", "SELECT count(*) FROM channel_preference WHERE app_user_id = ?"),
            Map.entry("recipient_rule", "SELECT count(*) FROM recipient_rule WHERE target_user_id = ?"),
            Map.entry("ai_message", "SELECT count(*) FROM ai_message m JOIN ai_conversation c ON c.ai_conversation_id = m.ai_conversation_id "
                    + "WHERE c.app_user_id = ?"),
            Map.entry("ai_conversation", "SELECT count(*) FROM ai_conversation WHERE app_user_id = ?"),
            Map.entry("ai_call", "SELECT count(*) FROM ai_call WHERE app_user_id = ?"));

    private static final List<String> ERASE = List.of(
            "DELETE FROM user_session WHERE app_user_id = ?",
            "DELETE FROM totp_factor WHERE app_user_id = ?",
            "DELETE FROM user_preference WHERE app_user_id = ?",
            "DELETE FROM space_assignment WHERE app_user_id = ?",
            "DELETE FROM notification WHERE recipient_id = ?",
            "DELETE FROM notification_consent WHERE app_user_id = ?",
            "DELETE FROM channel_preference WHERE app_user_id = ?",
            "DELETE FROM recipient_rule WHERE target_user_id = ?",
            "DELETE FROM ai_conversation WHERE app_user_id = ?", // los mensajes caen en cascada
            "DELETE FROM ai_call WHERE app_user_id = ?",
            "UPDATE work_item SET assignee_id = NULL WHERE assignee_id = ?");

    private final JdbcClient jdbc;
    private final Clock clock;

    PrivacyService(JdbcClient jdbc, Clock clock) {
        this.jdbc = jdbc;
        this.clock = clock;
    }

    /** Todo lo que se guarda de la persona, en un solo documento (FE-94); sin secretos del segundo factor ni conversaciones de otros. */
    public Map<String, Object> export(UUID userId) {
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("generated_at", OffsetDateTime.now(clock.withZone(ZoneOffset.UTC)));
        out.put("profile", rows("SELECT email, display_name, role, status, created_at, last_login_at FROM app_user WHERE app_user_id = ?", userId));
        out.put("space_assignments", rows("SELECT space_id, created_at FROM space_assignment WHERE app_user_id = ?", userId));
        out.put("preferences", rows("SELECT prefs, version, updated_at FROM user_preference WHERE app_user_id = ?", userId));
        out.put("channel_preference", rows("SELECT preferred_channel, updated_at FROM channel_preference WHERE app_user_id = ?", userId));
        out.put("notification_consents", rows(
                "SELECT channel, granted, decided_at, notice_version FROM notification_consent WHERE app_user_id = ? ORDER BY decided_at", userId));
        out.put("reservations", rows("SELECT reservation_id, space_id, status, starts_at, ends_at, party_size, created_at "
                + "FROM reservation WHERE app_user_id = ? ORDER BY starts_at", userId));
        out.put("notifications", rows("SELECT notification_id, space_id, source_kind, channel, state, created_at, read_at "
                + "FROM notification WHERE recipient_id = ? ORDER BY created_at", userId));
        out.put("assistant_usage", rows("SELECT ts, status, model, tokens_in, tokens_out FROM ai_call WHERE app_user_id = ? ORDER BY ts", userId));
        out.put("assistant_conversations", rows("""
                SELECT c.ai_conversation_id, c.title, c.created_at, c.expires_at,
                       (SELECT coalesce(jsonb_agg(jsonb_build_object('role', m.role, 'content', m.content, 'created_at', m.created_at)
                                                  ORDER BY m.created_at), '[]'::jsonb)::text
                          FROM ai_message m WHERE m.ai_conversation_id = c.ai_conversation_id) AS messages
                  FROM ai_conversation c WHERE c.app_user_id = ? ORDER BY c.created_at
                """, userId));
        out.put("sessions", rows("SELECT created_at, last_seen_at, ip_trunc, user_agent FROM user_session WHERE app_user_id = ? ORDER BY created_at", userId));
        out.put("audit_actions", rows("SELECT ts, action, entity_type, space_id FROM audit_log WHERE actor_id = ? ORDER BY ts DESC LIMIT 1000", userId));
        return out;
    }

    /**
     * Borra los datos personales y anonimiza la cuenta; luego verifica en la misma transacción que no quede ninguna fila personal y que la
     * cuenta no conserve correo ni nombre. Si queda algo, lanza y la transacción del llamador se revierte. Devuelve lo borrado por tabla.
     * Debe llamarse dentro de una transacción.
     */
    public Map<String, Integer> eraseAndVerify(UUID userId) {
        Map<String, Integer> deleted = new LinkedHashMap<>();
        for (String sql : ERASE) {
            deleted.merge(sql.split(" ")[sql.startsWith("DELETE") ? 2 : 1], jdbc.sql(sql).param(userId).update(), Integer::sum);
        }
        jdbc.sql("""
                UPDATE app_user SET status = 'anonymized', email = 'anonimo-' || app_user_id || '@invalid',
                       display_name = 'Persona eliminada', subject = 'anonymized-' || app_user_id, updated_at = now()
                WHERE app_user_id = ?
                """).param(userId).update();
        Map<String, Integer> residual = verify(userId);
        if (!residual.isEmpty()) {
            throw new IllegalStateException("Quedaron datos personales tras el borrado: " + residual.keySet());
        }
        return deleted;
    }

    /** Tablas que aún tienen filas de la persona (vacío si el borrado es completo) y, si la cuenta conserva datos, {@code app_user}. */
    public Map<String, Integer> verify(UUID userId) {
        Map<String, Integer> residual = new LinkedHashMap<>();
        PERSONAL.forEach((table, sql) -> {
            Integer n = jdbc.sql(sql).param(userId).query(Integer.class).single();
            if (n > 0) {
                residual.put(table, n);
            }
        });
        int identified = jdbc.sql("""
                SELECT count(*) FROM app_user
                 WHERE app_user_id = ? AND (status <> 'anonymized' OR email NOT LIKE 'anonimo-%@invalid' OR display_name <> 'Persona eliminada')
                """).param(userId).query(Integer.class).single();
        if (identified > 0) {
            residual.put("app_user", identified);
        }
        return residual;
    }

    private List<Map<String, Object>> rows(String sql, UUID userId) {
        return jdbc.sql(sql).param(userId).query().listOfRows();
    }
}
