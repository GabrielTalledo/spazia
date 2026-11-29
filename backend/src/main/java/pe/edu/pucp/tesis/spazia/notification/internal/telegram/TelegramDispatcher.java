package pe.edu.pucp.tesis.spazia.notification.internal.telegram;

import io.micrometer.core.instrument.MeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.notification.api.TelegramChannel;
import pe.edu.pucp.tesis.spazia.notification.api.TelegramChannel.SendResult;

/**
 * Despachador de la cola de Telegram (FE-37, INV-10, SPEC-026 R16): comprueba interruptor, vínculo y asignación antes de llamar al
 * canal, envía fuera de la transacción, reintenta hasta 3 veces y descarta lo que lleva más de 24 h.
 */
@Component
class TelegramDispatcher {

    private static final int BATCH = 50;
    private static final Duration LEASE = Duration.ofMinutes(2);
    private static final Duration MAX_AGE = Duration.ofHours(24);

    private record Due(UUID id, UUID recipient, String text, int attempts) {
    }

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final TelegramChannel channel;
    private final ObjectProvider<MeterRegistry> meters;
    private final Clock clock;

    TelegramDispatcher(JdbcClient jdbc, TransactionTemplate tx, TelegramChannel channel, ObjectProvider<MeterRegistry> meters,
                       Clock clock) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.channel = channel;
        this.meters = meters;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${spazia.notification.telegram-dispatch-interval-ms:30000}",
            initialDelayString = "${spazia.notification.telegram-dispatch-interval-ms:30000}")
    void run() {
        dispatch(clock.instant());
    }

    /** Envía lo vencido a {@code now}; devuelve cuántos mensajes aceptó el canal. */
    int dispatch(Instant now) {
        boolean enabled = channel.available();
        List<Due> due = tx.execute(s -> claim(now, enabled));
        int sent = 0;
        for (Due message : due) {
            SendResult result = channel.send(message.recipient(), message.text());
            finish(message, result, now);
            sent += result == SendResult.SENT ? 1 : 0;
        }
        return sent;
    }

    private List<Due> claim(Instant now, boolean enabled) {
        OffsetDateTime at = utc(now);
        jdbc.sql("""
                UPDATE notification n SET state = 'cancelled', last_error = 'Canal apagado o sin vínculo'
                 WHERE n.channel = 'telegram' AND n.state IN ('pending', 'sending') AND n.next_attempt_at <= :now
                   AND (NOT :enabled OR NOT EXISTS (
                        SELECT 1 FROM telegram_link l
                          JOIN app_user u ON u.app_user_id = l.app_user_id AND u.role = 'operator' AND u.status = 'active'
                          JOIN space_assignment sa ON sa.app_user_id = l.app_user_id
                         WHERE l.app_user_id = n.recipient_id AND sa.space_id = n.space_id))
                """).param("now", at).param("enabled", enabled).update();
        jdbc.sql("""
                UPDATE notification SET state = 'failed', last_error = 'Sin entrega dentro del plazo'
                 WHERE channel = 'telegram' AND state IN ('pending', 'sending') AND next_attempt_at <= :now
                   AND (created_at < :oldest OR attempts >= 3)
                """).param("now", at).param("oldest", utc(now.minus(MAX_AGE))).update();
        List<Due> due = jdbc.sql("""
                SELECT notification_id, recipient_id, payload ->> 'text', attempts FROM notification
                 WHERE channel = 'telegram' AND state IN ('pending', 'sending') AND next_attempt_at <= :now
                 ORDER BY next_attempt_at LIMIT :limit FOR UPDATE SKIP LOCKED
                """).param("now", at).param("limit", BATCH)
                .query((rs, n) -> new Due(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getInt(4) + 1))
                .list();
        due.forEach(d -> jdbc.sql("UPDATE notification SET state = 'sending', attempts = ?, next_attempt_at = ? "
                + "WHERE notification_id = ?").params(d.attempts(), utc(now.plus(LEASE)), d.id()).update());
        return due;
    }

    private void finish(Due message, SendResult result, Instant now) {
        String state = switch (result) {
            case SENT -> "sent";
            case NOT_LINKED, DISABLED -> "cancelled";
            case FAILED -> message.attempts() >= 3 ? "failed" : "pending";
        };
        jdbc.sql("UPDATE notification SET state = :state, sent_at = CAST(:sent AS timestamptz), next_attempt_at = :next, "
                        + "last_error = :error WHERE notification_id = :id")
                .param("state", state).param("sent", result == SendResult.SENT ? utc(now) : null)
                .param("next", utc(now.plus(Duration.ofMinutes(message.attempts()))))
                .param("error", result == SendResult.SENT ? null : "Telegram: " + result.name().toLowerCase(Locale.ROOT))
                .param("id", message.id()).update();
        MeterRegistry registry = meters.getIfAvailable();
        if (registry != null) {
            registry.counter("notification.telegram.sent", "result", result.name().toLowerCase(Locale.ROOT)).increment();
        }
    }

    private static OffsetDateTime utc(Instant i) {
        return i.atOffset(ZoneOffset.UTC);
    }
}
