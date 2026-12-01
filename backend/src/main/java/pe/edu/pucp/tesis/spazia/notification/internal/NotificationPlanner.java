package pe.edu.pucp.tesis.spazia.notification.internal;

import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import pe.edu.pucp.tesis.spazia.notification.internal.email.EmailDates;
import pe.edu.pucp.tesis.spazia.notification.internal.email.EmailKind;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.alerting.AlertChanged;
import pe.edu.pucp.tesis.spazia.alerting.api.query.AlertQuery;
import pe.edu.pucp.tesis.spazia.booking.ClosureScheduled;
import pe.edu.pucp.tesis.spazia.reporting.ReportReady;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;
import tools.jackson.databind.json.JsonMapper;

/**
 * Decide quién recibe qué por cada evento (RF-13, FE-108, FE-32, DLT-015). Primero registra el aviso en la plataforma, ya entregado, y
 * después deja el correo en la cola de salida para el despachador: ningún canal externo se llama aquí (INV-10). El correo exige
 * consentimiento vigente; en el silencio de la regla espera a su fin, salvo severidad alta.
 */
@Component
class NotificationPlanner {

    private static final Map<String, String> SEVERITY = Map.of("low", "baja", "medium", "media", "high", "alta");

    private final RecipientQueries recipients;
    private final NotificationStore store;
    private final SpaceDirectory spaces;
    private final JsonMapper json;
    private final AlertQuery alerts;

    NotificationPlanner(RecipientQueries recipients, NotificationStore store, SpaceDirectory spaces, JsonMapper json,
                        AlertQuery alerts) {
        this.recipients = recipients;
        this.store = store;
        this.spaces = spaces;
        this.json = json;
        this.alerts = alerts;
    }

    /** Alerta abierta (etapa inicial) o escalada (etapa de escalamiento); los demás cambios no generan avisos nuevos. */
    int onAlert(AlertChanged e, Instant now) {
        String stage = switch (e.change()) {
            case "opened" -> "initial";
            case "escalated" -> "escalation";
            default -> null;
        };
        if (stage == null) {
            return 0;
        }
        ZoneId zone = zone(e.spaceId());
        String payload = alertPayload(e, stage);
        boolean high = "high".equals(e.severity());
        String template = high ? "alert_critical" : "alert_raised";
        EmailKind kind = high ? EmailKind.ALERT_CRITICAL : EmailKind.ALERT;
        int created = 0;
        for (RecipientQueries.Rule rule : recipients.rules(e.spaceId(), stage, e.severity())) {
            for (UUID person : recipients.members(e.spaceId(), rule)) {
                created += platform(e.spaceId(), "alert", e.alertId(), e.alertId(), person, rule.ruleId(), stage, template, payload, now);
                if ("email".equals(rule.channel()) && consented(person)) {
                    Optional<Instant> defer = QuietHours.deferUntil(e.severity(), rule.quietEnabled(), rule.quietStart(), rule.quietEnd(),
                            now, zone);
                    if (defer.isEmpty() && e.quiet() && !"high".equals(e.severity())) {
                        continue;
                    }
                    created += store.insert(new NotificationStore.NewNotification(e.spaceId(), "alert", e.alertId(), e.alertId(), person,
                            rule.ruleId(), stage, "email", "pending", defer.orElse(now), template, payload, kind), now) ? 1 : 0;
                }
            }
        }
        return created;
    }

    /**
     * Cierre o mantenimiento que liberó reservas: un aviso por persona afectada (FE-32, NE-03). Es la cancelación de su reserva, así que
     * el correo solo exige el consentimiento, como las demás cancelaciones, sin mirar el canal preferido (SPEC-021 R9 y R12, DLT-044);
     * el tipo activo lo comprueba el despachador.
     */
    int onClosure(ClosureScheduled e, Instant now) {
        if (!e.notifyAffected()) {
            return 0;
        }
        String payload = closurePayload(e);
        int created = 0;
        for (UUID person : recipients.reservationHolders(e.spaceId(), e.affectedReservationIds())) {
            created += platform(e.spaceId(), "closure", e.closureId(), null, person, null, "initial", "reservation_cancelled", payload, now);
            if (consented(person)) {
                created += email(e.spaceId(), "closure", e.closureId(), null, person, null, "initial", "reservation_cancelled", payload, now, now);
            }
        }
        return created;
    }

    /** Reporte listo (F-05, FE-73): un aviso por administrador u operador del espacio, con el enlace autenticado de descarga. */
    int onReport(ReportReady e, Instant now) {
        String payload = reportPayload(e);
        int created = 0;
        for (UUID person : recipients.reportRecipients(e.spaceId())) {
            created += platform(e.spaceId(), "report", e.reportId(), null, person, null, "initial", "report_ready", payload, now);
            if ("email".equals(store.preferredChannel(person)) && consented(person)) {
                created += email(e.spaceId(), "report", e.reportId(), null, person, null, "initial", "report_ready", payload, now, now);
            }
        }
        return created;
    }

    private boolean consented(UUID person) {
        return store.consent(person, "email").orElse(false);
    }

    private int platform(UUID space, String kind, UUID source, UUID alert, UUID person, UUID rule, String stage, String tpl, String payload,
                         Instant now) {
        return store.insert(new NotificationStore.NewNotification(space, kind, source, alert, person, rule, stage, "platform", "sent", now,
                tpl, payload), now) ? 1 : 0;
    }

    private int email(UUID space, String kind, UUID source, UUID alert, UUID person, UUID rule, String stage, String tpl, String payload,
                      Instant next, Instant now) {
        return store.insert(new NotificationStore.NewNotification(space, kind, source, alert, person, rule, stage, "email", "pending", next,
                tpl, payload), now) ? 1 : 0;
    }

    private ZoneId zone(UUID spaceId) {
        try {
            return spaces.timezone(spaceId);
        } catch (RuntimeException ex) {
            return ZoneId.of("America/Lima");
        }
    }

    private String alertPayload(AlertChanged e, String stage) {
        String level = SEVERITY.getOrDefault(e.severity(), e.severity());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("title", "initial".equals(stage) ? "Alerta de severidad " + level : "Alerta sin atender de severidad " + level);
        m.put("body", "initial".equals(stage) ? "Se abrió una alerta en el espacio. Revísala en el panel."
                : "La alerta sigue abierta sin reconocer. Revísala en el panel.");
        m.put("severity", e.severity());
        String space = recipients.spaceName(e.spaceId());
        String when = EmailDates.dateTime(e.at());
        m.put("detail", when + " · " + space + " · " + m.get("body"));
        AlertQuery.Procedure procedure = alerts.procedure(e.spaceId(), e.alertRuleId());
        String steps = procedure.numberedSteps();
        List<List<String>> rows = new ArrayList<>(List.of(List.of("Fecha y hora", when), List.of("Espacio", space),
                List.of("Severidad", level), List.of("Descripción", String.valueOf(m.get("body")))));
        // CAMBIO-019: el procedimiento de la regla reemplaza a la recomendación genérica; el compositor escapa el texto.
        if (steps.isEmpty()) {
            rows.add(List.of("Acción recomendada", "high".equals(e.severity()) ? "Revisa el espacio de inmediato y registra la atención."
                    : "Revisa la alerta en el panel y reconócela."));
        } else {
            rows.add(List.of("Qué hacer", steps));
        }
        if (procedure.consequence() != null) {
            rows.add(List.of("Si no se atiende", procedure.consequence()));
        }
        m.put("rows", rows);
        // CAMBIO-011: el botón del correo abre la alerta en la consola de operación, no la bandeja.
        m.put("path", NotificationLinks.alertPath(e.spaceId(), e.alertId()));
        return json.writeValueAsString(m);
    }

    private String closurePayload(ClosureScheduled e) {
        boolean maintenance = "maintenance".equals(e.reason());
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("title", maintenance ? "Mantenimiento programado" : "Cierre programado");
        m.put("body", "Tu reserva quedó liberada porque el espacio no estará disponible en ese horario. Elige otro horario en el panel.");
        m.put("starts_at", e.startsAt().toString());
        m.put("ends_at", e.endsAt().toString());
        String space = recipients.spaceName(e.spaceId());
        String slot = EmailDates.slot(e.startsAt(), e.endsAt());
        m.put("detail", slot + " · " + space + " · " + m.get("body"));
        m.put("rows", List.of(List.of("Espacio", space), List.of("No disponible", slot),
                List.of("Motivo", maintenance ? "Mantenimiento del espacio" : "Cierre del espacio")));
        m.put("paragraphs", List.of(String.valueOf(m.get("body"))));
        m.put("path", "/notificaciones");
        return json.writeValueAsString(m);
    }

    private String reportPayload(ReportReady e) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("title", "Tu reporte está listo");
        m.put("body", "El reporte del " + e.periodStart() + " al " + e.periodEnd() + " ya se puede descargar desde el panel.");
        m.put("download_path", e.downloadPath());
        return json.writeValueAsString(m);
    }
}
