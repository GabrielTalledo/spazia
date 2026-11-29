package pe.edu.pucp.tesis.spazia.operations.internal;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler;
import pe.edu.pucp.tesis.spazia.scheduling.TaskType;

/**
 * Purga por retención de los datos con plazo (03 §8, DLT-025, DAT-03): borra en lotes de 1000, cada uno en su propia transacción, para no
 * bloquear la base. {@code app_log} (30 días) y {@code audit_log} (1 año) vencen por partición y se mantienen en
 * {@code maintain_log_partitions()}, porque la aplicación no puede borrar filas de esos registros (DLT-019). Cada ejecución deja una fila de auditoría con lo borrado por tabla (FE-94). Idempotente.
 */
@Component
class RetentionPurgeHandler implements ScheduledTaskHandler {

    static final int BATCH = 1000;
    /** Tope de lotes por ejecución: una purga atrasada continúa en la siguiente ventana y no acapara la base. */
    static final int MAX_BATCHES = 500;

    /** Regla de retención: tabla y condición fijas (nunca vienen del usuario). */
    record Rule(String name, String table, String expired) {
    }

    /** SPEC-029: las incidencias cerradas se conservan 2 años. */
    private static final String INCIDENT_EXPIRED = "closed_at < now() - interval '2 years'";

    /** Una incidencia que venza después de soltar los enlaces espera a la siguiente ejecución y no choca con su tarea. */
    private static final String INCIDENT_UNLINKED =
            " AND NOT EXISTS (SELECT 1 FROM work_item w WHERE w.incident_id = incident.incident_id)";

    static final List<Rule> RULES = List.of(
            new Rule("ai_call", "ai_call", "ts < now() - interval '90 days'"),
            new Rule("ai_conversation", "ai_conversation", "expires_at < now()"),
            new Rule("user_session", "user_session", "idle_expires_at < now() OR absolute_expires_at < now()"),
            new Rule("reservation", "reservation", "ends_at < now() - interval '12 months'"),
            new Rule("incident", "incident", INCIDENT_EXPIRED + INCIDENT_UNLINKED));

    private static final Logger LOG = LoggerFactory.getLogger(RetentionPurgeHandler.class);

    private final JdbcClient jdbc;
    private final AuditTrail audit;

    RetentionPurgeHandler(JdbcClient jdbc, AuditTrail audit) {
        this.jdbc = jdbc;
        this.audit = audit;
    }

    @Override
    public TaskType type() {
        return TaskType.PURGE;
    }

    @Override
    public void run(TaskContext context) {
        Map<String, Integer> purged = purgeAll();
        jdbc.sql("SELECT maintain_log_partitions()").query().singleRow();
        audit.system("operations.retention.purged", "scheduled_task", context.scheduledTaskId(), null, Map.of("purged", purged));
        LOG.info("Purga por retención terminada (ejecución {}): {}", context.taskRunId(), purged);
    }

    /** Aplica todas las reglas y devuelve las filas borradas por tabla. */
    Map<String, Integer> purgeAll() {
        Map<String, Integer> result = new LinkedHashMap<>();
        // La tarea de una incidencia la sobrevive: se le quita el texto copiado del reporte (minimización de datos personales,
        // DPR-099) y el enlace antes de borrarla (fk_work_item_incident).
        jdbc.sql("UPDATE work_item w SET description = replace(w.description, i.description, ''), incident_id = NULL "
                + "FROM incident i WHERE w.incident_id = i.incident_id AND i." + INCIDENT_EXPIRED).update();
        for (Rule rule : RULES) {
            result.put(rule.name(), purge(rule));
        }
        return result;
    }

    private int purge(Rule rule) {
        int total = 0;
        for (int i = 0; i < MAX_BATCHES; i++) {
            int n = jdbc.sql("DELETE FROM " + rule.table() + " WHERE ctid IN (SELECT ctid FROM " + rule.table() + " WHERE "
                    + rule.expired() + " LIMIT " + BATCH + ")").update();
            total += n;
            if (n < BATCH) {
                break;
            }
        }
        return total;
    }
}
