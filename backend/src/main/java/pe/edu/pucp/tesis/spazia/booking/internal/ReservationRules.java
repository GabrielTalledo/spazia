package pe.edu.pucp.tesis.spazia.booking.internal;

import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.space.SpaceProfile;

/**
 * Reglas de la solicitud de reserva que no necesitan la base (FE-02, FE-08): coherencia del intervalo, cupo, duración y alineación a la
 * franja, anticipación y horario de apertura. Cada rechazo lleva el motivo estable del contrato para un mensaje claro en la interfaz.
 */
public final class ReservationRules {

    private ReservationRules() {
    }

    public static void check(Policy policy, SpaceProfile space, Instant from, Instant to, int party, Instant now) {
        check(policy, space, from, to, party, now, false);
    }

    /** {@code startedAllowed}: admite una franja ya empezada y sin terminar, solo al aceptar su oferta (DPR-084). */
    static void check(Policy policy, SpaceProfile space, Instant from, Instant to, int party, Instant now, boolean startedAllowed) {
        if (from == null || to == null || !from.isBefore(to)) {
            throw new BookingException(400, null, null, List.of(new FieldIssue("ends_at", "El fin debe ser posterior al inicio.")));
        }
        if (party < 1 || party > space.capacity()) {
            throw new BookingException(400, "party_size_invalid", "El grupo debe ser de 1 a " + space.capacity() + " personas.",
                    List.of(new FieldIssue("party_size", "Indica entre 1 y " + space.capacity() + " personas.")));
        }
        if (from.isBefore(now) && !(startedAllowed && now.isBefore(to))) {
            throw new BookingException(400, "policy_advance", "No puedes reservar un horario que ya empezó.");
        }
        long minutes = Duration.between(from, to).toMinutes();
        boolean wholeMinutes = Duration.between(from, to).toSeconds() % 60 == 0;
        if (!wholeMinutes || minutes < policy.minMinutes() || minutes > policy.maxMinutes() || minutes % policy.slotMinutes() != 0
                || !aligned(from, space.timezone(), policy.slotMinutes())) {
            throw new BookingException(400, "policy_duration", "La reserva debe durar entre " + policy.minMinutes() + " y "
                    + policy.maxMinutes() + " minutos, en bloques de " + policy.slotMinutes() + " minutos.");
        }
        if (from.isAfter(now.plus(Duration.ofDays(policy.maxAdvanceDays())))) {
            throw new BookingException(400, "policy_advance", "Solo puedes reservar con hasta " + policy.maxAdvanceDays()
                    + " días de anticipación.");
        }
        for (Instant t = from; t.isBefore(to); t = t.plus(Duration.ofMinutes(policy.slotMinutes()))) {
            if (!space.openingHours().isOpen(t, space.timezone())) {
                throw new BookingException(400, "outside_hours", "El espacio está cerrado en ese horario.");
            }
        }
    }

    /** El inicio cae en un múltiplo de la franja contado desde la medianoche local del espacio. */
    static boolean aligned(Instant t, ZoneId zone, int slotMinutes) {
        var local = t.atZone(zone);
        return local.getSecond() == 0 && local.getNano() == 0 && (local.getHour() * 60 + local.getMinute()) % slotMinutes == 0;
    }
}
