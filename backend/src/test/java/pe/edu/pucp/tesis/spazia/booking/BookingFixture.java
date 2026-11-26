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
final class BookingFixture {

    static final ZoneId LIMA = ZoneId.of("America/Lima");
    static final String ORIGIN = "http://localhost:5173";

    private final JdbcClient jdbc;

    BookingFixture(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    UUID space(int capacity) {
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

    UUID person(String role) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:id, 'test', :id::text, :mail, 'Persona', '#445566', :role, 'active')
                """).param("id", id).param("mail", id + "@example.test").param("role", role).update();
        return id;
    }

    static RequestPostProcessor as(UUID userId, String role) {
        return authentication(new UsernamePasswordAuthenticationToken(new Actor(userId, role), null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    /** Instante de la hora local indicada, {@code daysAhead} días después de hoy. */
    static Instant at(int daysAhead, int hour) {
        return LocalDate.now(LIMA).plusDays(daysAhead).atTime(hour, 0).atZone(LIMA).toInstant();
    }

    static String body(Instant from, Instant to, int party) {
        return "{\"starts_at\":\"%s\",\"ends_at\":\"%s\",\"party_size\":%d}".formatted(from, to, party);
    }
}
