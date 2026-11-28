package pe.edu.pucp.tesis.spazia.notification.internal;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import pe.edu.pucp.tesis.spazia.notification.internal.email.EmailDates;

/**
 * Cuándo sale el único recordatorio de una reserva (SPEC-021 R10, DLT-044): 24 h antes si se reservó con más de 36 h, si no 2 h antes;
 * ninguno con menos de 2 h; en silencio (22:00–07:00) se adelanta al último instante permitido o se omite.
 */
final class ReminderRules {

    private static final Duration MINIMUM = Duration.ofHours(2);

    record Plan(String state, Instant dueAt) {
    }

    private ReminderRules() {
    }

    static Plan plan(Instant bookedAt, Instant startsAt, LocalTime quietStart, LocalTime quietEnd) {
        Duration lead = Duration.between(bookedAt, startsAt);
        if (lead.compareTo(MINIMUM) < 0) {
            return new Plan("skipped_late", startsAt.minus(MINIMUM));
        }
        Instant due = startsAt.minus(lead.compareTo(Duration.ofHours(36)) > 0 ? Duration.ofHours(24) : MINIMUM);
        ZonedDateTime local = due.atZone(EmailDates.LIMA);
        LocalTime time = local.toLocalTime();
        if (!time.isBefore(quietStart) || time.isBefore(quietEnd)) {
            ZonedDateTime quietBegan = (time.isBefore(quietEnd) ? local.toLocalDate().minusDays(1) : local.toLocalDate())
                    .atTime(quietStart).atZone(EmailDates.LIMA);
            Instant moved = quietBegan.minusMinutes(1).toInstant();
            boolean fits = !moved.isBefore(bookedAt) && Duration.between(moved, startsAt).compareTo(MINIMUM) >= 0;
            return new Plan(fits ? "scheduled" : "skipped_quiet_hours", fits ? moved : due);
        }
        return new Plan("scheduled", due);
    }
}
