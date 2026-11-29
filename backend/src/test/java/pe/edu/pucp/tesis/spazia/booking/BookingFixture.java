package pe.edu.pucp.tesis.spazia.booking;

import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import pe.edu.pucp.tesis.spazia.shared.Actor;

/** Datos de las pruebas de reservas: espacio abierto de 06:00 a 22:00 en Lima, personas con su sesión simulada y horas futuras. */
public final class BookingFixture {

    public static final ZoneId LIMA = ZoneId.of("America/Lima");
    public static final String ORIGIN = "http://localhost:5173";

    private final JdbcClient jdbc;

    public BookingFixture(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public UUID space(int capacity) {
        UUID id = UUID.randomUUID();
        String day = "[[\"06:00\",\"22:00\"]]";
        jdbc.sql("""
                INSERT INTO space (space_id, name, slug, kind, capacity, opening_hours, color, public_data_enabled, status)
                VALUES (:s, 'Cancha', :slug, 'court', :cap, CAST(:hours AS jsonb), '#112233', false, 'active')
                """).param("s", id).param("slug", id.toString().replace("-", "").substring(0, 10)).param("cap", capacity)
                .param("hours", "{\"mon\":%1$s,\"tue\":%1$s,\"wed\":%1$s,\"thu\":%1$s,\"fri\":%1$s,\"sat\":%1$s,\"sun\":%1$s}".formatted(day))
                .update();
        return id;
    }

    public UUID person(String role) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:id, 'test', :id::text, :mail, 'Persona', '#445566', :role, 'active')
                """).param("id", id).param("mail", id + "@example.test").param("role", role).update();
        return id;
    }

    /** Evento público con cupo ({@code capacity} nulo = sin cupo) y {@code registered} inscritos previos, con sus filas (F5). */
    public UUID event(UUID spaceId, Instant from, Instant to, Integer capacity, int registered) {
        UUID slot = slot(spaceId, "event", from, to);
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO event (event_id, space_id, calendar_slot_id, title, description, is_public, capacity, registered_count)
                VALUES (?, ?, ?, 'Clase abierta', '', true, ?, ?)
                """).param(id).param(spaceId).param(slot).param(capacity).param(registered).update();
        for (int i = 0; i < registered; i++) {
            jdbc.sql("INSERT INTO event_registration (registration_id, event_id, space_id, app_user_id, status) "
                    + "VALUES (?, ?, ?, ?, 'registered')").param(UUID.randomUUID()).param(id).param(spaceId).param(person("user"))
                    .update();
        }
        return id;
    }

    /** Cierre de mantenimiento que ocupa la franja (INV-04). */
    public UUID closure(UUID spaceId, Instant from, Instant to) {
        UUID slot = slot(spaceId, "closure", from, to);
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO closure (closure_id, space_id, calendar_slot_id, reason, description, notify_affected) "
                + "VALUES (?, ?, ?, 'maintenance', '', false)").param(id).param(spaceId).param(slot).update();
        return id;
    }

    /** Política con lista de espera y check-in indicados y los topes por persona (F5). */
    public void policy(UUID spaceId, boolean waitlist, boolean checkInRequired, int maxActive, int maxDaily) {
        jdbc.sql("""
                INSERT INTO booking_policy (space_id, slot_minutes, min_minutes, max_minutes, max_advance_days, max_active_per_user,
                                            cancel_deadline_minutes, no_show_release_minutes, waitlist_enabled, max_per_day_per_user,
                                            check_in_required, waitlist_offer_minutes, updated_at)
                VALUES (?, 60, 60, 120, 14, ?, 60, 15, ?, ?, ?, 30, now())
                """).param(spaceId).param(maxActive).param(waitlist).param(maxDaily).param(checkInRequired).update();
    }

    private UUID slot(UUID spaceId, String kind, Instant from, Instant to) {
        UUID slot = UUID.randomUUID();
        jdbc.sql("INSERT INTO calendar_slot (calendar_slot_id, space_id, slot, kind, status) "
                        + "VALUES (?, ?, tstzrange(CAST(? AS timestamptz), CAST(? AS timestamptz), '[)'), ?, 'active')")
                .param(slot).param(spaceId).param(utc(from)).param(utc(to)).param(kind).update();
        return slot;
    }

    public static java.time.OffsetDateTime utc(Instant at) {
        return java.time.OffsetDateTime.ofInstant(at, java.time.ZoneOffset.UTC);
    }

    public static RequestPostProcessor as(UUID userId, String role) {
        return authentication(new UsernamePasswordAuthenticationToken(new Actor(userId, role), null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    /** Instante de la hora local indicada, {@code daysAhead} días después de hoy. */
    public static Instant at(int daysAhead, int hour) {
        return LocalDate.now(LIMA).plusDays(daysAhead).atTime(hour, 0).atZone(LIMA).toInstant();
    }

    public static String body(Instant from, Instant to, int party) {
        return "{\"starts_at\":\"%s\",\"ends_at\":\"%s\",\"party_size\":%d}".formatted(from, to, party);
    }
}
