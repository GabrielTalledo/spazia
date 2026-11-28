package pe.edu.pucp.tesis.spazia.integration.internal;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.LinkedHashMap;
import java.util.Map;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.alerting.AlertChanged;
import pe.edu.pucp.tesis.spazia.devices.NodeStatusChanged;
import pe.edu.pucp.tesis.spazia.reporting.ReportReady;
import pe.edu.pucp.tesis.spazia.scheduling.TaskRunFinished;

/**
 * Traduce los eventos de dominio a CloudEvents en la bandeja de salida (SPEC-022 R10, §2.1 F; D-44). Los oyentes persistidos de
 * Spring Modulith reintentan si la transacción falla y el {@code event_id} determinista evita entregas duplicadas. El cuerpo no
 * lleva rutas de descarga, personas ni identificadores de nodos.
 */
@Component
class WebhookOutboxListener {

    private final WebhookOutbox outbox;
    private final PublicReadModel reads;

    WebhookOutboxListener(WebhookOutbox outbox, PublicReadModel reads) {
        this.outbox = outbox;
        this.reads = reads;
    }

    @ApplicationModuleListener
    void on(AlertChanged e) {
        String type = switch (e.change()) {
            case "opened" -> "alert.opened";
            case "closed" -> "alert.closed";
            default -> null;
        };
        if (type == null || e.spaceId() == null) {
            return;
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("alert_id", e.alertId().toString());
        data.put("space_id", e.spaceId().toString());
        data.put("rule_id", e.alertRuleId() == null ? null : e.alertRuleId().toString());
        data.put("severity", e.severity());
        data.put("state", e.state());
        data.put("at", utc(e.at()));
        outbox.publish(e.spaceId(), type, WebhookOutbox.eventId(type, e.alertId(), e.at()), "alert/" + e.alertId(), e.at(), data);
    }

    @ApplicationModuleListener
    void on(ReportReady e) {
        if (e.spaceId() == null) {
            return;
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("report_id", e.reportId().toString());
        data.put("space_id", e.spaceId().toString());
        data.put("kind", e.kind());
        data.put("period_start", e.periodStart().toString());
        data.put("period_end", e.periodEnd().toString());
        data.put("format", e.format());
        outbox.publish(e.spaceId(), "report.ready", WebhookOutbox.eventId("report.ready", e.reportId(), Instant.EPOCH),
                "report/" + e.reportId(), Instant.now(), data);
    }

    @ApplicationModuleListener
    void on(TaskRunFinished e) {
        if (e.spaceId() == null || e.spaceId().isEmpty()) {
            return;
        }
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("task_run_id", e.taskRunId().toString());
        data.put("scheduled_task_id", e.scheduledTaskId().toString());
        data.put("space_id", e.spaceId().get().toString());
        data.put("kind", e.kind());
        data.put("status", "succeeded".equals(e.status()) ? "succeeded" : "failed");
        data.put("scheduled_for", utc(e.scheduledFor()));
        data.put("finished_at", utc(e.finishedAt()));
        outbox.publish(e.spaceId().get(), "task_run.finished",
                WebhookOutbox.eventId("task_run.finished", e.taskRunId(), e.finishedAt()), "task-run/" + e.taskRunId(),
                e.finishedAt(), data);
    }

    @ApplicationModuleListener
    void on(NodeStatusChanged e) {
        if (e.spaceId() == null) {
            return;
        }
        String label = reads.nodeLabel(e.nodeId());
        Map<String, Object> data = new LinkedHashMap<>();
        data.put("space_id", e.spaceId().toString());
        data.put("node_label", label);
        data.put("state", e.state());
        data.put("at", utc(e.at()));
        outbox.publish(e.spaceId(), "node.status_changed", WebhookOutbox.eventId("node.status_changed", e.nodeId(), e.at()),
                "node/" + label, e.at(), data);
    }

    private static String utc(Instant at) {
        return at.truncatedTo(ChronoUnit.MICROS).toString();
    }
}
