package pe.edu.pucp.tesis.spazia.notification.internal.work;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.format.DateTimeFormatter;
import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.notification.internal.Broadcasts;
import pe.edu.pucp.tesis.spazia.operations.IncidentReported;
import pe.edu.pucp.tesis.spazia.operations.WorkItemAssigned;
import pe.edu.pucp.tesis.spazia.operations.WorkItemOverdue;

/**
 * Avisos de incidencias y tareas (FE-20, FE-24; SPEC-029 R7, R13): bandeja y, a quien lo consiente, correo, solo a personal activo
 * del espacio. La deduplicación por origen, persona y canal hace inofensiva la entrega repetida de un evento.
 */
@Component
class WorkNotifier {

    private static final Map<String, String> CATEGORIES = Map.of("infrastructure", "Infraestructura", "equipment", "Equipamiento",
            "cleanliness", "Limpieza", "safety", "Seguridad", "other", "Otro");
    private static final DateTimeFormatter DATE = DateTimeFormatter.ofPattern("dd/MM/yyyy");

    private final JdbcClient jdbc;
    private final Broadcasts broadcasts;
    private final Clock clock;

    WorkNotifier(JdbcClient jdbc, Broadcasts broadcasts, Clock clock) {
        this.jdbc = jdbc;
        this.broadcasts = broadcasts;
        this.clock = clock;
    }

    /** Solo los operadores asignados al espacio de la incidencia. */
    @ApplicationModuleListener
    void on(IncidentReported event) {
        List<UUID> operators = jdbc.sql("""
                SELECT u.app_user_id FROM app_user u JOIN space_assignment a ON a.app_user_id = u.app_user_id
                 WHERE a.space_id = ? AND u.role = 'operator' AND u.status = 'active'
                """).param(event.spaceId()).query(UUID.class).list();
        send(new Broadcasts.Content(event.spaceId(), "incident", event.incidentId(), "incident_reported", "Nueva incidencia reportada",
                "Categoría: " + CATEGORIES.getOrDefault(event.category(), "Otro") + ".", "/ops/incidents"), operators);
    }

    @ApplicationModuleListener
    void on(WorkItemAssigned event) {
        send(new Broadcasts.Content(event.spaceId(), "work_item", event.workItemId(), "work_item_assigned", "Tienes una tarea asignada",
                event.title(), "/ops/board"), staff(event.spaceId(), List.of(event.assigneeId())));
    }

    /** Cada etapa y cada fecha límite son un origen distinto: un aviso por persona y etapa. */
    @ApplicationModuleListener
    void on(WorkItemOverdue event) {
        UUID source = UUID.nameUUIDFromBytes(
                (event.workItemId() + "/" + event.stage() + "/" + event.dueOn()).getBytes(StandardCharsets.UTF_8));
        String title = "escalation".equals(event.stage()) ? "Una tarea sigue vencida" : "Tarea vencida";
        send(new Broadcasts.Content(event.spaceId(), "work_item", source, "work_item_overdue", title,
                event.title() + " · venció el " + DATE.format(event.dueOn()) + ".", "/ops/board"),
                staff(event.spaceId(), event.recipientIds()));
    }

    private void send(Broadcasts.Content content, List<UUID> people) {
        broadcasts.platformAndEmail(content, people, clock.instant());
    }

    /** De los destinatarios propuestos, quienes siguen siendo personal activo con acceso al espacio. */
    private List<UUID> staff(UUID spaceId, Collection<UUID> candidates) {
        if (candidates.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                SELECT u.app_user_id FROM app_user u
                 WHERE u.app_user_id IN (:ids) AND u.status = 'active' AND (u.role = 'admin' OR (u.role = 'operator'
                       AND EXISTS (SELECT 1 FROM space_assignment a WHERE a.app_user_id = u.app_user_id AND a.space_id = :space)))
                """).param("ids", candidates).param("space", spaceId).query(UUID.class).list();
    }
}
