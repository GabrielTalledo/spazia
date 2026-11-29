package pe.edu.pucp.tesis.spazia.notification.internal.newsletter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.notification.internal.approval.ApprovalService;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler.TaskContext;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import tools.jackson.databind.json.JsonMapper;

/** Boletín por tarea programada con reloj fijo (FE-31, NE-06, D-16, SPEC-026 R6 a R8). */
@SpringBootTest(properties = "spazia.scheduling.poll-enabled=false")
@AutoConfigureMockMvc
class NewsletterDeliveryTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final ZoneId LIMA = ZoneId.of("America/Lima");

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    NewsletterStore store;
    @Autowired
    NewsletterSubject subject;
    @Autowired
    ApprovalService approvals;
    @Autowired
    TransactionTemplate tx;

    @Test
    @DisplayName("Boletín: una edición por ventana, el correo espera al fin del silencio y un boletín cancelado no sale")
    void sendsOncePerWindowAndNeverWhenCancelled() throws Exception {
        LocalDate day = LocalDate.of(2031, 1, 1).plusDays(ThreadLocalRandom.current().nextInt(0, 3000));
        Instant night = day.atTime(23, 0).atZone(LIMA).toInstant();
        UUID space = space();
        UUID operator = operator(space);
        MockHttpServletResponse created = send("/api/v1/spaces/" + space + "/newsletters", operator, """
                {"title":"Boletín del parque","body":"Novedades.","audience":{"kind":"space_users"},
                 "schedule":{"frequency":"weekly","weekday":1,"time":"23:00"},"include_latest_bulletin":false}
                """);
        assertThat(created.getStatus()).isEqualTo(201);
        UUID newsletter = UUID.fromString(JSON.readTree(created.getContentAsString()).path("newsletter_id").asString());
        UUID task = jdbc.sql("SELECT scheduled_task_id FROM newsletter WHERE newsletter_id = ?").param(newsletter).query(UUID.class)
                .single();
        NewsletterTaskHandler handler = new NewsletterTaskHandler(store, subject, approvals, tx, Clock.fixed(night, ZoneOffset.UTC));

        handler.run(window(task, space, newsletter, night));
        handler.run(window(task, space, newsletter, night));

        UUID issue = jdbc.sql("SELECT issue_id FROM newsletter_issue WHERE newsletter_id = ? AND status = 'sent'").param(newsletter)
                .query(UUID.class).single();
        assertThat(channels(issue)).containsExactly("email", "platform");
        assertThat(jdbc.sql("SELECT next_attempt_at FROM notification WHERE source_id = ? AND channel = 'email'").param(issue)
                .query((rs, n) -> rs.getObject(1, OffsetDateTime.class).toInstant()).single())
                .isEqualTo(day.plusDays(1).atTime(7, 0).atZone(LIMA).toInstant());

        assertThat(send("/api/v1/spaces/" + space + "/newsletters/" + newsletter + "/cancel", operator, "").getStatus())
                .isEqualTo(200);
        handler.run(window(task, space, newsletter, night.plus(7, ChronoUnit.DAYS)));

        assertThat(jdbc.sql("SELECT count(*) FROM newsletter_issue WHERE newsletter_id = ?").param(newsletter).query(Long.class)
                .single()).isEqualTo(1);
    }

    private static TaskContext window(UUID task, UUID space, UUID newsletter, Instant scheduledFor) {
        return new TaskContext(task, UUID.randomUUID(), Optional.of(space), scheduledFor, 1, LIMA,
                Map.of("newsletter_id", newsletter.toString()));
    }

    private List<String> channels(UUID source) {
        return jdbc.sql("SELECT channel FROM notification WHERE source_id = ? ORDER BY channel").param(source).query(String.class)
                .list();
    }

    private MockHttpServletResponse send(String path, UUID operator, String body) throws Exception {
        var caller = authentication(new UsernamePasswordAuthenticationToken(new Actor(operator, "operator"), null,
                List.of(new SimpleGrantedAuthority("ROLE_operator"))));
        return mvc.perform(post(path).with(caller).header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t")
                .contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse();
    }

    private UUID space() {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO space (space_id, name, slug, kind, capacity, opening_hours, color, public_data_enabled, status)
                VALUES (:s, 'Parque', :slug, 'park', 40, '{}'::jsonb, '#112233', false, 'active')
                """).param("s", id).param("slug", id.toString().replace("-", "").substring(0, 10)).update();
        return id;
    }

    /** Operador asignado que consiente el correo. */
    private UUID operator(UUID space) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:id, 'test', :id::text, :mail, 'Persona', '#445566', 'operator', 'active')
                """).param("id", id).param("mail", id + "@example.test").update();
        jdbc.sql("INSERT INTO space_assignment (app_user_id, space_id) VALUES (?, ?)").param(id).param(space).update();
        jdbc.sql("""
                INSERT INTO notification_consent (notification_consent_id, app_user_id, channel, granted, decided_at, notice_version)
                VALUES (?, ?, 'email', true, now(), 'v1')
                """).param(UUID.randomUUID()).param(id).update();
        return id;
    }
}
