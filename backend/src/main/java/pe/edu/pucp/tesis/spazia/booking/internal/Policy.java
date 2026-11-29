package pe.edu.pucp.tesis.spazia.booking.internal;

import java.util.ArrayList;
import java.util.List;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;

/**
 * Política de reservas de un espacio (FE-08, RF-10) validada en el servidor. Sin fila guardada rige {@link #DEFAULT}
 * [SUPUESTO: los maestros no fijan las cifras; el operador las edita].
 */
public record Policy(int slotMinutes, int minMinutes, int maxMinutes, int maxAdvanceDays, int maxActivePerUser, int cancelDeadlineMinutes,
                     int noShowReleaseMinutes, boolean waitlistEnabled, int maxPerDayPerUser, boolean checkInRequired,
                     int waitlistOfferMinutes) {

    static final Policy DEFAULT = new Policy(60, 60, 120, 14, 3, 60, 15, false, 1);

    /** Política sin los campos de F5 (SPEC-025): sin check-in obligatorio y 30 minutos de oferta. */
    Policy(int slotMinutes, int minMinutes, int maxMinutes, int maxAdvanceDays, int maxActivePerUser, int cancelDeadlineMinutes,
           int noShowReleaseMinutes, boolean waitlistEnabled, int maxPerDayPerUser) {
        this(slotMinutes, minMinutes, maxMinutes, maxAdvanceDays, maxActivePerUser, cancelDeadlineMinutes, noShowReleaseMinutes,
                waitlistEnabled, maxPerDayPerUser, false, 30);
    }

    /** Errores de coherencia de los límites; vacío si la política es válida. */
    List<FieldIssue> issues() {
        List<FieldIssue> out = new ArrayList<>();
        if (slotMinutes < 1 || slotMinutes > 1440) {
            out.add(new FieldIssue("slot_minutes", "La franja debe durar entre 1 y 1440 minutos."));
        }
        if (minMinutes < 1) {
            out.add(new FieldIssue("min_minutes", "La duración mínima debe ser de al menos 1 minuto."));
        }
        if (maxMinutes < minMinutes) {
            out.add(new FieldIssue("max_minutes", "La duración máxima no puede ser menor que la mínima."));
        }
        if (slotMinutes >= 1 && (minMinutes % slotMinutes != 0 || maxMinutes % slotMinutes != 0)) {
            out.add(new FieldIssue("slot_minutes", "Las duraciones mínima y máxima deben ser múltiplos de la franja."));
        }
        if (maxAdvanceDays < 0 || maxAdvanceDays > 366) {
            out.add(new FieldIssue("max_advance_days", "La anticipación debe estar entre 0 y 366 días."));
        }
        if (maxActivePerUser < 1 || maxActivePerUser > 1000) {
            out.add(new FieldIssue("max_active_per_user", "Debe permitirse al menos una reserva activa por persona."));
        }
        if (maxPerDayPerUser < 1 || maxPerDayPerUser > 1000) {
            out.add(new FieldIssue("max_per_day_per_user", "Debe permitirse al menos una reserva por persona y día."));
        }
        if (cancelDeadlineMinutes < 0 || noShowReleaseMinutes < 0) {
            out.add(new FieldIssue("cancel_deadline_minutes", "Los plazos no pueden ser negativos."));
        }
        if (waitlistOfferMinutes < 5 || waitlistOfferMinutes > 1440) {
            out.add(new FieldIssue("waitlist_offer_minutes", "La oferta de la lista de espera debe durar entre 5 y 1440 minutos."));
        }
        if (Math.max(Math.max(slotMinutes, maxMinutes), Math.max(cancelDeadlineMinutes, noShowReleaseMinutes)) > Short.MAX_VALUE) {
            out.add(new FieldIssue("max_minutes", "Un valor excede el máximo admitido."));
        }
        return out;
    }
}
