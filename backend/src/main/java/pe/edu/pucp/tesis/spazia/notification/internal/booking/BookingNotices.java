package pe.edu.pucp.tesis.spazia.notification.internal.booking;

import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.modulith.events.ApplicationModuleListener;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.booking.EventRegistrationChanged;
import pe.edu.pucp.tesis.spazia.booking.ReservationReleased;
import pe.edu.pucp.tesis.spazia.booking.ReservationSeriesOccurrenceConflicted;
import pe.edu.pucp.tesis.spazia.booking.WaitlistOfferIssued;
import pe.edu.pucp.tesis.spazia.notification.internal.Broadcasts;
import pe.edu.pucp.tesis.spazia.notification.internal.email.EmailDates;

/**
 * Avisos a la persona afectada por los eventos de F5 de {@code booking} (SPEC-025 §2.2, R6, R9, R16; D-17; DPR-091): bandeja siempre
 * y correo según consentimiento y tipo activo, con el silencio nocturno y el presupuesto de {@link Broadcasts} (DLT-015). El origen
 * se deriva de datos del dominio y no del {@code eventId}: un reenvío del mismo hecho no duplica el aviso
 * ({@code uq_notification_dedup}).
 */
@Component
class BookingNotices {

    /** Silencio nocturno de {@link Broadcasts} (DLT-015): solo para decidir si el correo de una oferta llegaría vencido. */
    private static final LocalTime QUIET_START = LocalTime.of(22, 0);
    private static final LocalTime QUIET_END = LocalTime.of(7, 0);
    private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("EEEE d 'de' MMMM, HH:mm", Locale.forLanguageTag("es-PE"));

    private final Broadcasts broadcasts;
    private final Clock clock;

    BookingNotices(Broadcasts broadcasts, Clock clock) {
        this.broadcasts = broadcasts;
        this.clock = clock;
    }

    /** R9: la oferta llega siempre a la bandeja; el correo, salvo que el silencio lo aplace hasta después del vencimiento. */
    @ApplicationModuleListener
    void onWaitlistOffer(WaitlistOfferIssued e) {
        boolean event = e.bookingEventId() != null;
        String when = e.slotStartsAt() == null || e.slotEndsAt() == null ? "" : EmailDates.slot(e.slotStartsAt(), e.slotEndsAt()) + ". ";
        String body = when + (event ? "Acepta la plaza antes del " : "Acéptala antes del ") + EmailDates.dateTime(e.offerExpiresAt())
                + (event ? " para inscribirte." : " para reservarla.");
        Broadcasts.Content content = new Broadcasts.Content(e.spaceId(), "waitlist_offer",
                key("waitlist_offer", e.waitlistEntryId(), e.offerExpiresAt()), "waitlist_offer",
                event ? "Se liberó una plaza en el evento que esperabas" : "Se liberó la franja que esperabas", body,
                event ? "/events" : "/bookings");
        Instant now = clock.instant();
        if (emailArrivesInTime(e.spaceId(), now, e.offerExpiresAt())) {
            broadcasts.platformAndEmail(content, List.of(e.userId()), now);
        } else {
            broadcasts.platform(content, List.of(e.userId()), now);
        }
    }

    /** R16: texto sin culpa. La liberación por cierre ya la avisa {@code ClosureScheduled} (FE-32), como la cancelación por cierre. */
    @ApplicationModuleListener
    void onReleased(ReservationReleased e) {
        if (e.reason() == ReservationReleased.Reason.CLOSURE) {
            return;
        }
        String body = EmailDates.slot(e.startsAt(), e.endsAt()) + ". No registramos tu llegada a tiempo, así que la franja quedó "
                + "disponible para otras personas. Esto no afecta tus próximas reservas.";
        send(new Broadcasts.Content(e.spaceId(), "reservation_released", e.reservationId(), "reservation_released",
                "Tu reserva se liberó", body, "/bookings"), e.userId());
    }

    /** R6: un único aviso por ocurrencia en conflicto. */
    @ApplicationModuleListener
    void onSeriesConflict(ReservationSeriesOccurrenceConflicted e) {
        String body = EmailDates.slot(e.startsAt(), e.endsAt()) + " ya estaba ocupada o cerrada, así que esa fecha no se reservó. "
                + "Las demás fechas de tu reserva semanal siguen igual.";
        send(new Broadcasts.Content(e.spaceId(), "series_conflict", key("series_conflict", e.seriesId(), e.startsAt()),
                "series_conflict", "Una fecha de tu reserva semanal no se pudo reservar", body, "/bookings"), e.userId());
    }

    /**
     * R1, R4 y R13: constancia de la inscripción, de su cancelación o de la plaza obtenida desde la lista de espera; nombra el evento
     * y su inicio en la hora del espacio (DPR-094).
     */
    @ApplicationModuleListener
    void onRegistration(EventRegistrationChanged e) {
        String event = eventLabel(e);
        String[] text = switch (e.change()) {
            case REGISTERED -> new String[] {"Inscripción confirmada", "Tu inscripción en " + event + " quedó registrada."};
            case CANCELLED -> new String[] {"Inscripción cancelada",
                    "Cancelaste tu inscripción en " + event + "; tu plaza quedó libre para otra persona."};
            case PROMOTED_FROM_WAITLIST -> new String[] {"Ya tienes plaza en el evento",
                    "Aceptaste la plaza que se liberó en " + event + " y tu inscripción quedó registrada."};
        };
        send(new Broadcasts.Content(e.spaceId(), "event_registration", key("event_registration", e.registrationId(), e.change()),
                "event_registration", text[0], text[1], "/events"), e.userId());
    }

    /** ««Título» (sábado 8 de marzo, 10:00)» en la zona del espacio; sin datos, «el evento». */
    private String eventLabel(EventRegistrationChanged e) {
        String title = e.eventTitle() == null || e.eventTitle().isBlank() ? "el evento" : "«" + e.eventTitle().strip() + "»";
        return e.eventStartsAt() == null ? title : title + " (" + WHEN.format(e.eventStartsAt().atZone(broadcasts.zone(e.spaceId()))) + ")";
    }

    private void send(Broadcasts.Content content, UUID user) {
        broadcasts.platformAndEmail(content, List.of(user), clock.instant());
    }

    /** Origen estable a partir de datos del dominio: el mismo hecho produce el mismo origen aunque llegue dos veces. */
    static UUID key(String kind, UUID id, Object detail) {
        return UUID.nameUUIDFromBytes((kind + "|" + id + "|" + detail).getBytes(StandardCharsets.UTF_8));
    }

    /** Falso si el correo caería en el silencio nocturno y su fin llega cuando la oferta ya venció. */
    private boolean emailArrivesInTime(UUID space, Instant now, Instant expiresAt) {
        ZonedDateTime local = now.atZone(broadcasts.zone(space));
        LocalTime t = local.toLocalTime();
        if (t.isBefore(QUIET_START) && !t.isBefore(QUIET_END)) {
            return true;
        }
        ZonedDateTime until = local.with(QUIET_END).withSecond(0).withNano(0);
        if (!until.isAfter(local)) {
            until = until.plusDays(1);
        }
        return until.toInstant().isBefore(expiresAt);
    }
}
