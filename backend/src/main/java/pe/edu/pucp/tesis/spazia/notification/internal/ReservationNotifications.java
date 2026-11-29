package pe.edu.pucp.tesis.spazia.notification.internal;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.booking.ExpectedCondition;
import pe.edu.pucp.tesis.spazia.booking.ExpectedConditionSource;
import pe.edu.pucp.tesis.spazia.booking.ReservationCancelled;
import pe.edu.pucp.tesis.spazia.booking.ReservationChanged;
import pe.edu.pucp.tesis.spazia.booking.ReservationConfirmed;
import pe.edu.pucp.tesis.spazia.notification.internal.email.EmailDates;
import tools.jackson.databind.json.JsonMapper;

/**
 * Correos y avisos de reserva a partir de los eventos de {@code booking} (SPEC-021 R9, FE-201): uno por evento (la clave de
 * deduplicación es el {@code eventId}) y planificación del recordatorio. Los cierres ya avisan por {@code ClosureScheduled} (FE-32), por
 * eso la cancelación por cierre aquí solo anula el recordatorio.
 */
@Component
class ReservationNotifications {

    private final JdbcClient jdbc;
    private final NotificationStore store;
    private final RecipientQueries recipients;
    private final ObjectProvider<ExpectedConditionSource> conditions;
    private final JsonMapper json;
    private final Clock clock;
    private final LocalTime quietStart;
    private final LocalTime quietEnd;

    ReservationNotifications(JdbcClient jdbc, NotificationStore store, RecipientQueries recipients,
                             ObjectProvider<ExpectedConditionSource> conditions, JsonMapper json, Clock clock,
                             @Value("${spazia.notification.quiet-start:22:00}") String quietStart,
                             @Value("${spazia.notification.quiet-end:07:00}") String quietEnd) {
        this.jdbc = jdbc;
        this.store = store;
        this.recipients = recipients;
        this.conditions = conditions;
        this.json = json;
        this.clock = clock;
        this.quietStart = LocalTime.parse(quietStart);
        this.quietEnd = LocalTime.parse(quietEnd);
    }

    @ApplicationModuleListener
    void onConfirmed(ReservationConfirmed e) {
        send(e.eventId(), e.spaceId(), e.userId(), "reservation_confirmed", "Reserva confirmada",
                details(e.spaceId(), e.startsAt(), e.endsAt(), e.partySize()), "");
        schedule(e.reservationId(), e.spaceId(), e.userId(), e.bookedAt(), e.startsAt());
    }

    @ApplicationModuleListener
    void onCancelled(ReservationCancelled e) {
        jdbc.sql("UPDATE reservation_reminder SET state = 'skipped_cancelled', decided_at = ? "
                        + "WHERE reservation_id = ? AND state = 'scheduled'")
                .param(NotificationStore.utc(clock.instant())).param(e.reservationId()).update();
        if (e.cancelledBy() == ReservationCancelled.CancelledBy.CLOSURE) {
            return;
        }
        List<List<String>> rows = cancelledRows(e);
        String motive = rows.get(2).get(1);
        send(e.eventId(), e.spaceId(), e.userId(), "reservation_cancelled", "Reserva cancelada", rows, " · Motivo: " + motive);
    }

    /** Filas del aviso de cancelación: quién canceló y, si lo hay, el motivo escrito por quien canceló (SPEC-028 T-23). */
    List<List<String>> cancelledRows(ReservationCancelled e) {
        String who = switch (e.cancelledBy()) {
            case USER -> "La cancelaste tú";
            case OPERATOR -> "La canceló el personal del espacio";
            default -> "Se liberó automáticamente";
        };
        String written = e.reason() == null ? "" : e.reason().strip();
        String motive = written.isEmpty() ? who : who + ": " + written;
        return List.of(List.of("Espacio", recipients.spaceName(e.spaceId())),
                List.of("Fecha y franja", EmailDates.slot(e.startsAt(), e.endsAt())), List.of("Motivo", motive));
    }

    @ApplicationModuleListener
    void onChanged(ReservationChanged e) {
        send(e.eventId(), e.spaceId(), e.userId(), "reservation_changed", "Reserva actualizada",
                details(e.spaceId(), e.startsAt(), e.endsAt(), e.partySize()), "");
        // Un recordatorio omitido se vuelve a planificar con la nueva hora; uno enviado se conserva (uno por reserva, R10).
        jdbc.sql("DELETE FROM reservation_reminder WHERE reservation_id = ? AND state <> 'sent'").param(e.reservationId()).update();
        schedule(e.reservationId(), e.spaceId(), e.userId(), clock.instant(), e.startsAt());
    }

    List<List<String>> details(UUID space, Instant from, Instant to, int party) {
        String expected = "";
        ExpectedConditionSource source = conditions.getIfAvailable();
        if (source != null) {
            var condition = source.expected(space, from, to);
            String label = condition == null ? null : ExpectedCondition.label(condition.level());
            expected = label == null ? "Sin datos suficientes todavía" : label;
        }
        return List.of(List.of("Espacio", recipients.spaceName(space)), List.of("Fecha y franja", EmailDates.slot(from, to)),
                List.of("Personas", String.valueOf(party)), List.of("Condición esperada", expected),
                List.of("Cancelación", "Puedes cancelar desde Mis reservas dentro del plazo del espacio"));
    }

    private void send(UUID eventId, UUID space, UUID user, String template, String title, List<List<String>> rows,
                      String bodySuffix) {
        Map<String, Object> m = new LinkedHashMap<>();
        String detail = rows.get(1).get(1) + " · " + rows.get(0).get(1);
        m.put("title", title);
        m.put("body", detail + bodySuffix);
        m.put("detail", detail);
        m.put("rows", rows);
        m.put("path", "/bookings");
        String payload = json.writeValueAsString(m);
        Instant now = clock.instant();
        store.insert(new NotificationStore.NewNotification(space, "reservation_event", eventId, null, user, null, "initial", "platform",
                "sent", now, template, payload), now);
        if (store.consent(user, "email").orElse(false)) {
            store.insert(new NotificationStore.NewNotification(space, "reservation_event", eventId, null, user, null, "initial", "email",
                    "pending", now, template, payload), now);
        }
    }

    private void schedule(UUID reservation, UUID space, UUID user, Instant bookedAt, Instant startsAt) {
        ReminderRules.Plan plan = ReminderRules.plan(bookedAt, startsAt, quietStart, quietEnd);
        jdbc.sql("""
                        INSERT INTO reservation_reminder (reservation_id, app_user_id, space_id, starts_at, due_at, state, created_at,
                                                          decided_at)
                        VALUES (:r, :u, :s, :start, :due, :state, :now, :decided)
                        ON CONFLICT (reservation_id) DO NOTHING
                        """)
                .param("r", reservation).param("u", user).param("s", space).param("start", NotificationStore.utc(startsAt))
                .param("due", NotificationStore.utc(plan.dueAt())).param("state", plan.state())
                .param("now", NotificationStore.utc(clock.instant()))
                .param("decided", "scheduled".equals(plan.state()) ? null : NotificationStore.utc(clock.instant())).update();
    }
}
