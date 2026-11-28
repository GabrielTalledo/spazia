package pe.edu.pucp.tesis.spazia.notification.internal;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.booking.ReservationLookup;
import pe.edu.pucp.tesis.spazia.notification.internal.email.EmailDates;
import pe.edu.pucp.tesis.spazia.notification.internal.email.EmailKind;
import tools.jackson.databind.json.JsonMapper;

/**
 * Emite los recordatorios vencidos (SPEC-021 R10 a R12): vuelve a comprobar la reserva y la preferencia del tipo. La plataforma lo
 * recibe sin necesidad de consentimiento (INV-10, DLT-015); el correo lo exige y, con más del 80 % del día usado contando lo encolado en
 * la misma pasada, el recordatorio se omite, no se difiere. {@code SKIP LOCKED} evita el doble envío entre réplicas.
 */
@Component
class ReminderDispatcher {

    private record Reminder(UUID reservationId, UUID user, UUID space, Instant startsAt) {
    }

    private record Slot(Instant from, Instant to, int party) {
    }

    private enum Outcome {
        SKIPPED, PLATFORM_ONLY, WITH_EMAIL
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final NotificationStore store;
    private final EmailPreferences preferences;
    private final ReservationNotifications reservations;
    private final ReservationLookup bookings;
    private final JsonMapper json;
    private final Clock clock;
    private final int dailyLimit;

    ReminderDispatcher(JdbcClient jdbc, TransactionTemplate tx, NotificationStore store, EmailPreferences preferences,
                       ReservationNotifications reservations, ReservationLookup bookings, JsonMapper json, Clock clock,
                       @Value("${spazia.notification.email.daily-budget:80}") int dailyLimit) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.store = store;
        this.preferences = preferences;
        this.reservations = reservations;
        this.bookings = bookings;
        this.json = json;
        this.clock = clock;
        this.dailyLimit = dailyLimit;
    }

    @Scheduled(fixedDelayString = "${spazia.notification.reminder-interval-ms:300000}",
            initialDelayString = "${spazia.notification.reminder-interval-ms:300000}")
    void tick() {
        dispatch(clock.instant());
    }

    /** Decide cada recordatorio vencido; devuelve cuántos se emitieron. */
    int dispatch(Instant now) {
        return tx.execute(s -> {
            List<Reminder> due = jdbc.sql("""
                            SELECT reservation_id, app_user_id, space_id, starts_at FROM reservation_reminder
                             WHERE state = 'scheduled' AND due_at <= ? ORDER BY due_at LIMIT 100 FOR UPDATE SKIP LOCKED
                            """)
                    .param(NotificationStore.utc(now))
                    .query((rs, i) -> new Reminder(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class),
                            rs.getObject(3, UUID.class), rs.getObject(4, OffsetDateTime.class).toInstant()))
                    .list();
            int sent = 0;
            int mails = 0;
            for (Reminder r : due) {
                Outcome outcome = decide(r, mails, now);
                sent += outcome == Outcome.SKIPPED ? 0 : 1;
                mails += outcome == Outcome.WITH_EMAIL ? 1 : 0;
            }
            return sent;
        });
    }

    /** {@code queued}: correos que esta pasada ya encoló y que el presupuesto del día todavía no refleja. */
    private Outcome decide(Reminder r, int queued, Instant now) {
        var slot = bookings.confirmed(r.space(), r.reservationId()).map(c -> new Slot(c.startsAt(), c.endsAt(), c.partySize()));
        if (slot.isEmpty()) {
            return close(r, "skipped_cancelled", null, now);
        }
        if (!slot.get().from().isAfter(now)) {
            return close(r, "skipped_late", null, now);
        }
        if (!preferences.enabled(r.user(), EmailKind.REMINDER)) {
            return close(r, "skipped_disabled", null, now);
        }
        boolean mail = store.consent(r.user(), "email").orElse(false);
        if (mail) {
            int[] budget = store.budget(now.atZone(EmailDates.LIMA).toLocalDate(), dailyLimit);
            if ((budget[1] + queued) * 10 > budget[0] * 8) {
                return close(r, "skipped_budget", null, now);
            }
        }
        close(r, "sent", emit(r, slot.get(), mail, now), now);
        return mail ? Outcome.WITH_EMAIL : Outcome.PLATFORM_ONLY;
    }

    /** Devuelve la notificación del correo o, sin él, la de la plataforma. */
    private UUID emit(Reminder r, Slot slot, boolean mail, Instant now) {
        List<List<String>> rows = reservations.details(r.space(), slot.from(), slot.to(), slot.party());
        String detail = rows.get(1).get(1) + " · " + rows.get(0).get(1);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("title", "Tu reserva se acerca");
        m.put("body", detail);
        m.put("detail", detail);
        m.put("rows", rows);
        m.put("path", "/bookings");
        String payload = json.writeValueAsString(m);
        for (String channel : mail ? List.of("platform", "email") : List.of("platform")) {
            store.insert(new NotificationStore.NewNotification(r.space(), "reminder", r.reservationId(), null, r.user(), null, "initial",
                    channel, "platform".equals(channel) ? "sent" : "pending", now, "reservation_reminder", payload), now);
        }
        return jdbc.sql("SELECT notification_id FROM notification WHERE source_kind = 'reminder' AND source_id = ? "
                        + "AND recipient_id = ? ORDER BY channel LIMIT 1")
                .param(r.reservationId()).param(r.user()).query(UUID.class).optional().orElse(null);
    }

    private Outcome close(Reminder r, String state, UUID notification, Instant now) {
        jdbc.sql("UPDATE reservation_reminder SET state = ?, notification_id = ?, decided_at = ? WHERE reservation_id = ?")
                .param(state).param(notification).param(NotificationStore.utc(now)).param(r.reservationId()).update();
        return Outcome.SKIPPED;
    }
}
