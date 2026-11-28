package pe.edu.pucp.tesis.spazia.notification.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.when;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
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
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import pe.edu.pucp.tesis.spazia.booking.ReservationConfirmed;
import pe.edu.pucp.tesis.spazia.identity.FavoriteSpaces;
import pe.edu.pucp.tesis.spazia.notification.NotificationChannel;
import pe.edu.pucp.tesis.spazia.notification.internal.email.EmailDates;
import pe.edu.pucp.tesis.spazia.notification.internal.email.EmailKind;
import pe.edu.pucp.tesis.spazia.reporting.DailyOpsReportsReady;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import tools.jackson.databind.json.JsonMapper;

/** Flujos de SPEC-021 contra la base: audiencia por rango, plantillas, métricas, correo de reserva, recordatorio y prioridad. */
@SpringBootTest
@AutoConfigureMockMvc
class CommsFlowTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    @Autowired
    NotificationStore store;

    @Autowired
    NoticeDeliveryStats stats;

    @Autowired
    ReservationNotifications reservations;

    @Autowired
    ReminderDispatcher reminders;

    @Autowired
    EmailDispatcher dispatcher;

    @Autowired
    ReportConsumers consumers;

    @Autowired
    NotificationChannel channel;

    @MockitoBean
    FavoriteSpaces favorites;

    private NotificationFixture fx;

    @BeforeEach
    void setUp() {
        fx = new NotificationFixture(jdbc);
    }

    private static RequestPostProcessor as(UUID user, String role) {
        return authentication(new UsernamePasswordAuthenticationToken(new Actor(user, role), null,
                List.of(new SimpleGrantedAuthority("ROLE_" + role))));
    }

    private MockHttpServletResponse write(String url, UUID space, UUID actor, String body) throws Exception {
        MockHttpServletRequestBuilder b = post(url, space).header("Origin", "http://localhost:5173").header("X-CSRF-Token", "t")
                .contentType(MediaType.APPLICATION_JSON).content(body);
        return mvc.perform(b.with(as(actor, "operator"))).andReturn().getResponse();
    }

    private UUID reservation(UUID space, UUID person, Instant start) {
        UUID slot = UUID.randomUUID();
        jdbc.sql("INSERT INTO calendar_slot (calendar_slot_id, space_id, slot, kind, status) "
                        + "VALUES (?, ?, tstzrange(?, ?), 'reservation', 'active')")
                .param(slot).param(space).param(NotificationStore.utc(start)).param(NotificationStore.utc(start.plusSeconds(3600)))
                .update();
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO reservation (reservation_id, space_id, calendar_slot_id, app_user_id, status, starts_at, ends_at, "
                        + "party_size) VALUES (?, ?, ?, ?, 'confirmed', ?, ?, 2)")
                .param(id).param(space).param(slot).param(person).param(NotificationStore.utc(start))
                .param(NotificationStore.utc(start.plusSeconds(3600))).update();
        return id;
    }

    private List<UUID> recipientsOf(MockHttpServletResponse created) throws Exception {
        UUID notice = UUID.fromString(JSON.readTree(created.getContentAsString()).path("notice_id").asString());
        return jdbc.sql("SELECT app_user_id FROM notice_recipient WHERE notice_id = ?").param(notice).query(UUID.class).list();
    }

    @Test
    @DisplayName("R4/CP-35: reservation_range solo llega a quien reservó en el rango; space_users, al favorito y a quien reservó")
    void audienceByKind() throws Exception {
        UUID space = fx.space();
        UUID author = fx.person("operator", space);
        UUID favorite = fx.person("user");
        UUID booked = fx.person("user");
        UUID outsider = fx.person("user");
        when(favorites.usersFavoriting(space)).thenReturn(Set.of(favorite));
        Instant start = NotificationFixture.futureDay(10, 0);
        reservation(space, booked, start);
        String base = "{\"kind\":\"info\",\"title\":\"Riego\",\"body\":\"Se riega la losa.\",\"status\":\"published\",";
        String range = base + "\"audience\":{\"kind\":\"reservation_range\",\"from\":\"%s\",\"to\":\"%s\"}}"
                .formatted(start.minusSeconds(1800), start.plusSeconds(1800));

        MockHttpServletResponse ranged = write("/api/v1/spaces/{s}/notices", space, author, range);
        MockHttpServletResponse users = write("/api/v1/spaces/{s}/notices", space, author,
                base + "\"audience\":{\"kind\":\"space_users\"}}");

        assertThat(ranged.getStatus()).isEqualTo(201);
        assertThat(recipientsOf(ranged)).containsExactly(booked);
        assertThat(users.getStatus()).isEqualTo(201);
        assertThat(recipientsOf(users)).contains(favorite, booked).doesNotContain(outsider);
    }

    @Test
    @DisplayName("R6: variable desconocida al guardar la plantilla y variable faltante al usarla, ambas 400")
    void templateVariables() throws Exception {
        UUID space = fx.space();
        UUID author = fx.person("operator", space);
        MockHttpServletResponse unknown = write("/api/v1/spaces/{s}/message-templates", space, author,
                "{\"name\":\"Cierre\",\"kind\":\"closure\",\"title_template\":\"Cierre\",\"body_template\":\"Desde {{fecha_inicio}}\"}");
        MockHttpServletResponse created = write("/api/v1/spaces/{s}/message-templates", space, author,
                "{\"name\":\"Riego\",\"kind\":\"closure\",\"title_template\":\"Cierre\",\"body_template\":\"Motivo: {{reason}}\"}");
        String template = JSON.readTree(created.getContentAsString()).path("template_id").asString();
        MockHttpServletResponse missing = write("/api/v1/spaces/{s}/notices", space, author,
                "{\"kind\":\"closure\",\"status\":\"published\",\"template_id\":\"" + template + "\",\"variables\":{}}");

        assertThat(unknown.getStatus()).isEqualTo(400);
        assertThat(unknown.getContentAsString()).contains("unknown_variable");
        assertThat(created.getStatus()).isEqualTo(201);
        assertThat(missing.getStatus()).isEqualTo(400);
        assertThat(missing.getContentAsString()).contains("missing_variable");
    }

    @Test
    @DisplayName("R7: un correo enviado, uno fallido y uno diferido se informan 1, 1 y 1; sin dato del proveedor, rebotes nulos")
    void deliveryStats() {
        UUID space = fx.space();
        UUID notice = UUID.randomUUID();
        Instant now = Instant.now();
        for (String state : List.of("sent", "failed", "pending_budget")) {
            store.insert(new NotificationStore.NewNotification(space, "notice", notice, null, fx.person("user"), null, "initial", "email",
                    state, now, "notice_published", "{\"title\":\"Aviso\"}"), now);
        }
        Map<String, Object> delivery = stats.of(notice);

        assertThat(delivery).containsEntry("email_sent", 1).containsEntry("email_failed", 1).containsEntry("email_pending", 1);
        assertThat(delivery.get("email_bounced")).isNull();
    }

    @Test
    @DisplayName("R9/R10: ReservationConfirmed entregado dos veces deja un solo correo y un solo recordatorio")
    void reservationEmailOncePerEvent() {
        UUID space = fx.space();
        UUID person = fx.person("user");
        fx.consent(person, true, Instant.now().minusSeconds(60));
        Instant start = NotificationFixture.futureDay(10, 0);
        UUID id = reservation(space, person, start);
        var event = new ReservationConfirmed(UUID.randomUUID(), id, space, person, start, start.plusSeconds(3600), 2,
                start.minus(Duration.ofHours(40)));

        reservations.onConfirmed(event);
        reservations.onConfirmed(event);

        // Los oyentes de módulo son asíncronos: se espera su efecto.
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(fx.count(event.eventId(), person, "email")).isEqualTo(1));
        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(jdbc.sql(
                        "SELECT due_at FROM reservation_reminder WHERE reservation_id = ?").param(id)
                .query((rs, i) -> rs.getObject(1, java.time.OffsetDateTime.class).toInstant()).list())
                .containsExactly(start.minus(Duration.ofHours(24))));
    }

    @Test
    @DisplayName("R10: con 65 de 80 correos usados en el día, el recordatorio vencido se omite (skipped_budget), no se difiere")
    void reminderSkippedOverBudget() {
        UUID space = fx.space();
        UUID person = fx.person("user");
        fx.consent(person, true, Instant.now().minusSeconds(60));
        Instant start = NotificationFixture.futureDay(12, 0);
        UUID id = reservation(space, person, start);
        Instant due = start.minus(Duration.ofHours(2));
        jdbc.sql("INSERT INTO reservation_reminder (reservation_id, app_user_id, space_id, starts_at, due_at, state, created_at) "
                        + "VALUES (?, ?, ?, ?, ?, 'scheduled', now())")
                .param(id).param(person).param(space).param(NotificationStore.utc(start)).param(NotificationStore.utc(due)).update();
        jdbc.sql("INSERT INTO notification_email_budget (day, daily_limit, used) VALUES (?, 80, 65) "
                        + "ON CONFLICT (day) DO UPDATE SET daily_limit = 80, used = 65")
                .param(due.atZone(EmailDates.LIMA).toLocalDate()).update();

        reminders.dispatch(due.plusSeconds(1));

        assertThat(jdbc.sql("SELECT state FROM reservation_reminder WHERE reservation_id = ?").param(id).query(String.class).single())
                .isEqualTo("skipped_budget");
        assertThat(fx.count(id, person, "email")).isZero();
    }

    @Test
    @DisplayName("R16: sin IA, cada operador asignado recibe un solo correo y una notificación del parte, sin narración")
    void dailyOpsOnePerOperator() {
        UUID space = fx.space();
        UUID operator = fx.person("operator", space);
        fx.consent(operator, true, Instant.now().minusSeconds(60));
        UUID report = UUID.randomUUID();
        LocalDate date = LocalDate.of(2034, 2, 3);
        jdbc.sql("""
                INSERT INTO daily_ops_report (daily_ops_report_id, space_id, report_date, status, sections, content_hash, narrative_status)
                VALUES (?, ?, ?, 'ready', CAST(? AS jsonb), ?, 'ai_disabled')
                """).param(report).param(space).param(date)
                .param("[{\"section\":\"yesterday\",\"label\":\"Ayer\",\"facts\":[{\"label\":\"Reservas\",\"value\":4,\"unit\":null,"
                        + "\"text\":null}]}]")
                .param("b".repeat(64)).update();
        UUID run = UUID.randomUUID();
        var event = new DailyOpsReportsReady(run, date, List.of(report), Instant.now());

        consumers.onDailyOps(event);
        consumers.onDailyOps(event);

        await().atMost(Duration.ofSeconds(10)).untilAsserted(() -> assertThat(fx.count(run, operator, "email")).isEqualTo(1));
        assertThat(fx.count(run, operator, "platform")).isEqualTo(1);
        String payload = jdbc.sql("SELECT payload::text FROM notification WHERE source_id = ? AND recipient_id = ? AND channel = 'email'")
                .param(run).param(operator).query(String.class).single();
        assertThat(payload).contains("Reservas").contains("\"paragraphs\": []");
    }

    @Test
    @DisplayName("R11: con un solo correo disponible en el día sale la alerta crítica y el recordatorio espera al día siguiente")
    void priorityUnderBudget() {
        fx.isolateQueue();
        UUID space = fx.space();
        UUID critical = fx.person("operator", space);
        UUID reminded = fx.person("user");
        Instant now = NotificationFixture.futureDay(9, 0);
        fx.consent(critical, true, now.minusSeconds(600));
        fx.consent(reminded, true, now.minusSeconds(600));
        UUID reminderSource = UUID.randomUUID();
        UUID alertSource = UUID.randomUUID();
        String payload = "{\"title\":\"Aviso\",\"body\":\"Detalle\"}";
        store.insert(new NotificationStore.NewNotification(space, "reminder", reminderSource, null, reminded, null, "initial", "email",
                "pending", now.minusSeconds(120), "reservation_reminder", payload, EmailKind.REMINDER), now.minusSeconds(120));
        store.insert(new NotificationStore.NewNotification(space, "system", alertSource, null, critical, null, "initial", "email",
                "pending", now.minusSeconds(60), "alert_critical", payload, EmailKind.ALERT_CRITICAL), now.minusSeconds(60));
        jdbc.sql("INSERT INTO notification_email_budget (day, daily_limit, used) VALUES (?, 80, 79) "
                        + "ON CONFLICT (day) DO UPDATE SET daily_limit = 80, used = 79")
                .param(now.atZone(EmailDates.LIMA).toLocalDate()).update();

        dispatcher.dispatch(now, 80);

        assertThat(fx.state(alertSource, critical, "email")).isEqualTo("sent");
        assertThat(fx.state(reminderSource, reminded, "email")).isEqualTo("pending_budget");
        assertThat(((InMemoryEmailChannel) channel).envelopes().getLast().idempotencyKey()).matches("[0-9a-f]{64}");
    }
}
