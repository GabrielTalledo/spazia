package pe.edu.pucp.tesis.spazia.notification.internal.telegram;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.alerting.AlertChanged;
import pe.edu.pucp.tesis.spazia.alerting.api.query.AlertQuery;
import pe.edu.pucp.tesis.spazia.notification.internal.Broadcasts;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler.TaskContext;

/**
 * Alertas por Telegram con un bot doble (FE-37, D-17, SD-15, SPEC-026 R13 a R16): vínculo por código de un uso, un aviso por episodio,
 * texto sin datos personales y nada sin vínculo.
 */
// El despachador programado no corre durante la prueba (su primera ejecución se aplaza un día): solo despacha la prueba.
@SpringBootTest(properties = {"spazia.scheduling.poll-enabled=false",
        "spazia.notification.telegram-dispatch-interval-ms=86400000"})
class TelegramAlertTest {

    private static final String NAME = "Rosa Huamán Quispe";
    private static final String PHONE = "987654321";

    @Autowired
    JdbcClient jdbc;
    @Autowired
    TelegramLinkStore store;
    @Autowired
    Broadcasts broadcasts;
    @Autowired
    AlertQuery alertQuery;
    @Autowired
    TransactionTemplate tx;
    @Autowired
    ObjectProvider<io.micrometer.core.instrument.MeterRegistry> meters;

    /** Bot doble: entrega las novedades dadas y registra lo enviado. */
    static final class FakeBot implements TelegramBotApi {
        final List<TelegramBotApi.Update> inbox = new CopyOnWriteArrayList<>();
        final List<Map.Entry<Long, String>> sent = new CopyOnWriteArrayList<>();

        @Override
        public boolean configured() {
            return true;
        }

        @Override
        public Optional<String> username() {
            return Optional.of("bot");
        }

        @Override
        public List<Update> updates(long offset) {
            List<Update> out = List.copyOf(inbox);
            inbox.clear();
            return out;
        }

        @Override
        public boolean send(long chatId, String text) {
            sent.add(Map.entry(chatId, text));
            return true;
        }

        List<String> to(long chat) {
            return sent.stream().filter(e -> e.getKey() == chat).map(Map.Entry::getValue).toList();
        }
    }

    @Test
    @DisplayName("Telegram: un aviso por episodio al chat vinculado, sin datos personales; sin vínculo o al desvincular no sale nada")
    void alertsOnlyLinkedChatsWithMinimalText() {
        FakeBot bot = new FakeBot();
        Clock clock = Clock.systemUTC();
        TelegramService channel = new TelegramService(bot, store, key -> true, tx, clock, Duration.ofMinutes(10));
        TelegramPollHandler poll = new TelegramPollHandler(bot, channel, store, tx, meters, clock);
        TelegramAlertListener listener = new TelegramAlertListener(channel, store, broadcasts, clock, alertQuery,
                "https://spazia.example");
        TelegramDispatcher dispatcher = new TelegramDispatcher(jdbc, tx, channel, meters, clock);

        UUID space = space();
        UUID linked = operator(space);
        UUID unlinked = operator(space);
        long chat = ThreadLocalRandom.current().nextLong(1_000_000_000L, 9_000_000_000L);
        String code = channel.issueLinkCode(linked).code();
        bot.inbox.add(new TelegramBotApi.Update(store.nextOffset() + 1, chat, "/start " + code));
        poll.run(new TaskContext(UUID.randomUUID(), UUID.randomUUID(), Optional.empty(), clock.instant(), 1, ZoneId.of("UTC"), Map.of()));
        assertThat(store.chatOf(linked)).contains(chat);
        assertThat(bot.to(chat)).containsExactly(TelegramPollHandler.CONFIRMATION);
        bot.sent.clear();

        UUID first = alert(space);
        UUID rule = jdbc.sql("SELECT alert_rule_id FROM alert WHERE alert_id = ?").param(first).query(UUID.class).single();
        jdbc.sql("UPDATE alert_rule SET response_steps = ?, consequence = ? WHERE alert_rule_id = ?")
                .param("Revisar el equipo\n- Avisar al encargado").param("El espacio queda sin datos").param(rule).update();
        AlertChanged opened = new AlertChanged(first, space, rule, "opened", "open", "high", Instant.now(), false);
        listener.on(opened);
        listener.on(opened);
        listener.on(changed(first, space, "escalated"));
        dispatcher.dispatch(clock.instant().plusSeconds(1));

        assertThat(bot.to(chat)).hasSize(1);
        String text = bot.to(chat).getFirst();
        assertThat(text).contains("https://spazia.example/").doesNotContain(NAME).doesNotContain("@").doesNotContain(PHONE);
        // CAMBIO-019: el procedimiento de la regla viaja en el aviso como lista numerada.
        assertThat(text).contains("Qué hacer:\n1. Revisar el equipo\n2. Avisar al encargado")
                .contains("Si no se atiende: El espacio queda sin datos");
        // CAMBIO-011: el enlace abre la alerta en la consola de operación con su espacio.
        assertThat(text).endsWith("https://spazia.example/ops/alerts?space=" + space + "&alert=" + first);
        assertThat(telegramRows(first, unlinked)).isZero();

        UUID second = alert(space);
        listener.on(changed(second, space, "opened"));
        assertThat(store.unlink(linked)).isTrue();
        dispatcher.dispatch(clock.instant().plusSeconds(1));
        assertThat(bot.to(chat)).hasSize(1);
        assertThat(jdbc.sql("SELECT state FROM notification WHERE alert_id = ? AND channel = 'telegram'").param(second)
                .query(String.class).single()).isEqualTo("cancelled");
    }

    private static AlertChanged changed(UUID alert, UUID space, String change) {
        return new AlertChanged(alert, space, null, change, "open", "high", Instant.now(), false);
    }

    private long telegramRows(UUID alert, UUID person) {
        return jdbc.sql("SELECT count(*) FROM notification WHERE alert_id = ? AND recipient_id = ? AND channel = 'telegram'")
                .param(alert).param(person).query(Long.class).single();
    }

    private UUID space() {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO space (space_id, name, slug, kind, capacity, opening_hours, color, public_data_enabled, status)
                VALUES (:s, 'Parque', :slug, 'park', 40, '{}'::jsonb, '#112233', false, 'active')
                """).param("s", id).param("slug", id.toString().replace("-", "").substring(0, 10)).update();
        return id;
    }

    /** Operador asignado con nombre, correo y teléfono reconocibles para comprobar que no salen en el texto. */
    private UUID operator(UUID space) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:id, 'test', :id::text, :mail, :name, '#445566', 'operator', 'active')
                """).param("id", id).param("mail", PHONE + "." + id + "@example.test").param("name", NAME).update();
        jdbc.sql("INSERT INTO space_assignment (app_user_id, space_id) VALUES (?, ?)").param(id).param(space).update();
        return id;
    }

    /** Alerta abierta con su regla deshabilitada (el motor no la toca). */
    private UUID alert(UUID space) {
        UUID rule = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO alert_rule (alert_rule_id, space_id, source, operator, hold_seconds, hysteresis, severity, enabled)
                VALUES (?, ?, 'node_silence', 'above', 0, 0, 'high', false)
                """).param(rule).param(space).update();
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO alert (alert_id, space_id, alert_rule_id, state, severity, opened_at) VALUES (?, ?, ?, 'open', 'high', now())")
                .param(id).param(space).param(rule).update();
        return id;
    }
}
