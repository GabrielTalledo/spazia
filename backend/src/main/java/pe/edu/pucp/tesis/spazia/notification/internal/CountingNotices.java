package pe.edu.pucp.tesis.spazia.notification.internal;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;

import pe.edu.pucp.tesis.spazia.devices.SnapshotQuotaHalfReached;
import pe.edu.pucp.tesis.spazia.notification.internal.email.EmailKind;
import pe.edu.pucp.tesis.spazia.occupancy.DriftSuspected;
import pe.edu.pucp.tesis.spazia.scheduling.TaskRunFinished;
import tools.jackson.databind.json.JsonMapper;

/**
 * Avisos a los administradores por deriva del conteo, uso de la mitad de las vistas instantáneas y respaldo fallido (SPEC-024
 * §2.1 F). La fila de la plataforma nace primero y el correo, solo con consentimiento y preferencia vigentes, queda pendiente
 * para el despachador (INV-10).
 */
@Component
class CountingNotices {

    private static final Logger LOG = LoggerFactory.getLogger(CountingNotices.class);
    private static final String TEMPLATE = "notice_published";

    private final RecipientQueries recipients;
    private final NotificationStore store;
    private final EmailPreferences preferences;
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final Clock clock;

    CountingNotices(RecipientQueries recipients, NotificationStore store, EmailPreferences preferences, JdbcClient jdbc,
            JsonMapper json, Clock clock) {
        this.recipients = recipients;
        this.store = store;
        this.preferences = preferences;
        this.jdbc = jdbc;
        this.json = json;
        this.clock = clock;
    }

    @ApplicationModuleListener
    void onDrift(DriftSuspected e) {
        // El episodio se identifica por nodo e instante: las dos métricas de un mismo episodio dan un solo aviso.
        UUID source = sourceOf("drift", e.nodeId(), e.at());
        String body = "El conteo de personas de un nodo de " + recipients.spaceName(e.spaceId())
                + " muestra señales de haber perdido precisión. Conviene revisar la cámara y las zonas, y repetir la validación.";
        deliver(e.spaceId(), source, "Posible pérdida de precisión del conteo", body, "/ops/devices");
    }

    @ApplicationModuleListener
    void onQuotaHalf(SnapshotQuotaHalfReached e) {
        UUID source = sourceOf("snapshot_quota", e.userId() + "|" + e.spaceId() + "|" + e.window(), e.at());
        String period = "day".equals(e.window()) ? "del día" : "de la hora";
        String person = jdbc.sql("SELECT display_name FROM app_user WHERE app_user_id = ?").param(e.userId())
                .query(String.class).optional().orElse("Una persona del equipo");
        String body = person + " ya usó la mitad de las vistas instantáneas " + period + " en "
                + recipients.spaceName(e.spaceId()) + ". Revisa en Auditoría que el uso sea el esperado.";
        deliver(e.spaceId(), source, "Uso elevado de la vista instantánea", body, "/admin/audit");
    }

    @ApplicationModuleListener
    void onTaskRun(TaskRunFinished e) {
        if (!"dump".equals(e.kind()) || !"failed".equals(e.status())) {
            return;
        }
        // El respaldo es global y la bandeja exige un espacio: se usa el más antiguo, siempre el mismo.
        UUID space = e.spaceId().orElseGet(() -> jdbc.sql("SELECT space_id FROM space ORDER BY created_at, space_id LIMIT 1")
                .query(UUID.class).optional().orElse(null));
        if (space == null) {
            LOG.warn("Falló el respaldo y no hay ningún espacio donde registrar el aviso");
            return;
        }
        String body = "No se pudo completar la copia de seguridad programada de la base de datos. "
                + "Revisa el estado en Respaldo antes de la próxima ejecución.";
        deliver(space, sourceOf("dump", e.taskRunId(), null), "Falló la copia de seguridad", body, "/admin/backup");
    }

    private static UUID sourceOf(String kind, Object key, Instant at) {
        return UUID.nameUUIDFromBytes((kind + "|" + key + "|" + at).getBytes(StandardCharsets.UTF_8));
    }

    private void deliver(UUID space, UUID source, String title, String body, String path) {
        Map<String, Object> payload = new LinkedHashMap<>();
        payload.put("title", title);
        payload.put("body", body);
        payload.put("detail", body);
        payload.put("rows", List.of());
        payload.put("paragraphs", List.of(body));
        payload.put("path", path);
        String content = json.writeValueAsString(payload);
        Instant now = clock.instant();
        for (UUID admin : recipients.activeAdmins()) {
            store.insert(new NotificationStore.NewNotification(space, "system", source, null, admin, null, "initial", "platform",
                    "sent", now, TEMPLATE, content), now);
            if (store.consent(admin, "email").orElse(false) && preferences.enabled(admin, EmailKind.ALERT)) {
                store.insert(new NotificationStore.NewNotification(space, "system", source, null, admin, null, "initial", "email",
                        "pending", now, TEMPLATE, content), now);
            }
        }
    }
}
