package pe.edu.pucp.tesis.spazia.notification.internal;

import java.sql.ResultSet;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.booking.ReservationLookup;
import pe.edu.pucp.tesis.spazia.identity.FavoriteSpaces;
import pe.edu.pucp.tesis.spazia.notification.internal.email.EmailDates;
import pe.edu.pucp.tesis.spazia.notification.internal.email.EmailKind;
import tools.jackson.databind.json.JsonMapper;

/**
 * Audiencia de un aviso, calculada en el servidor y materializada al publicar (SPEC-021 R4, FE-29): solo cuentas activas. Cada persona
 * recibe el aviso en la plataforma y, si se pidió correo y lo permite, por correo.
 */
@Component
class NoticeAudiences {

    static final Duration RECENT = Duration.ofDays(180);

    record Audience(String kind, Instant from, Instant to) {
    }

    private record Published(String title, String body, String audienceKind, Instant from, Instant to, boolean sendEmail) {
    }

    private final JdbcClient jdbc;
    private final FavoriteSpaces favorites;
    private final ReservationLookup reservations;
    private final NotificationStore store;
    private final EmailPreferences preferences;
    private final RecipientQueries recipients;
    private final JsonMapper json;

    NoticeAudiences(JdbcClient jdbc, FavoriteSpaces favorites, ReservationLookup reservations, NotificationStore store,
                    EmailPreferences preferences, RecipientQueries recipients, JsonMapper json) {
        this.jdbc = jdbc;
        this.favorites = favorites;
        this.reservations = reservations;
        this.store = store;
        this.preferences = preferences;
        this.recipients = recipients;
        this.json = json;
    }

    /** Personas y motivo; el primer motivo que aplica gana (favorito, reserva reciente, operador asignado). */
    Map<UUID, String> resolve(UUID space, Audience audience, Instant now) {
        Map<UUID, String> out = new LinkedHashMap<>();
        if ("reservation_range".equals(audience.kind())) {
            reservations.holdersOverlapping(space, audience.from(), audience.to()).forEach(u -> out.put(u, "reservation_in_range"));
            out.keySet().removeIf(u -> recipients.email(u).isEmpty());
            return out;
        }
        favorites.usersFavoriting(space).forEach(u -> out.put(u, "favorite"));
        reservations.holdersSince(space, now.minus(RECENT)).forEach(u -> out.putIfAbsent(u, "recent_reservation"));
        jdbc.sql("SELECT sa.app_user_id FROM space_assignment sa JOIN app_user u ON u.app_user_id = sa.app_user_id "
                        + "WHERE sa.space_id = ? AND u.role = 'operator'")
                .param(space).query(UUID.class).list().forEach(u -> out.putIfAbsent(u, "assigned_operator"));
        out.keySet().removeIf(u -> recipients.email(u).isEmpty());
        return out;
    }

    boolean wantsEmail(UUID user) {
        return store.consent(user, "email").orElse(false) && preferences.enabled(user, EmailKind.NOTICE);
    }

    /** Audiencia real del aviso guardado; vacía si no la tiene (solo tablero). */
    Map<UUID, String> of(UUID space, UUID notice, Instant now) {
        Published p = read(space, notice);
        return p.audienceKind() == null ? Map.of() : resolve(space, new Audience(p.audienceKind(), p.from(), p.to()), now);
    }

    /** Materializa la audiencia, ya calculada, de un aviso recién publicado. Idempotente. */
    int publish(UUID space, UUID notice, Map<UUID, String> people, Instant now) {
        if (people.isEmpty()) {
            return 0;
        }
        Published p = read(space, notice);
        String payload = payload(space, p, now);
        people.forEach((user, reason) -> {
            boolean mail = p.sendEmail() && wantsEmail(user);
            jdbc.sql("INSERT INTO notice_recipient (notice_id, app_user_id, reason, email_planned, created_at) VALUES (?, ?, ?, ?, ?) "
                            + "ON CONFLICT DO NOTHING")
                    .param(notice).param(user).param(reason).param(mail).param(NotificationStore.utc(now)).update();
            insert(space, notice, user, "platform", "sent", payload, now);
            if (mail) {
                insert(space, notice, user, "email", "pending", payload, now);
            }
        });
        return people.size();
    }

    private Published read(UUID space, UUID notice) {
        return jdbc.sql("SELECT title, body, audience_kind, audience_from, audience_to, send_email FROM notice "
                        + "WHERE space_id = ? AND notice_id = ?")
                .param(space).param(notice)
                .query((rs, i) -> new Published(rs.getString(1), rs.getString(2), rs.getString(3), instant(rs, 4), instant(rs, 5),
                        rs.getBoolean(6)))
                .single();
    }

    private void insert(UUID space, UUID notice, UUID user, String channel, String state, String payload, Instant now) {
        store.insert(new NotificationStore.NewNotification(space, "notice", notice, null, user, null, "initial", channel, state, now,
                "notice_published", payload), now);
    }

    private String payload(UUID space, Published p, Instant now) {
        String name = recipients.spaceName(space);
        String when = EmailDates.dateTime(now);
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("title", p.title());
        m.put("body", p.body());
        m.put("detail", when + " · " + name + " · " + p.body());
        m.put("rows", List.of(List.of("Espacio", name), List.of("Publicado", when)));
        m.put("paragraphs", List.of(p.body()));
        m.put("path", "/notices");
        return json.writeValueAsString(m);
    }

    private static Instant instant(ResultSet rs, int column) throws java.sql.SQLException {
        OffsetDateTime t = rs.getObject(column, OffsetDateTime.class);
        return t == null ? null : t.toInstant();
    }
}
