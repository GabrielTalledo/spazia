package pe.edu.pucp.tesis.spazia.notification.internal;

import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import pe.edu.pucp.tesis.spazia.notification.internal.email.EmailKind;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Persistencia de {@code notification} y del presupuesto diario de correo (D-17, INV-10, CP-11, CP-37). La inserción ignora el
 * duplicado de origen, persona y canal ({@code uq_notification_dedup}, {@code uq_notification_alert_recipient_channel}): así un episodio
 * produce un solo aviso por persona y canal aunque varias reglas o el escalamiento la elijan.
 */
@Component
class NotificationStore {

    /** Aviso por crear. {@code alertId} solo cuando el origen es una alerta. */
    record NewNotification(UUID spaceId, String sourceKind, UUID sourceId, UUID alertId, UUID recipientId, UUID ruleId, String stage,
                           String channel, String state, Instant nextAttemptAt, String template, String payload, EmailKind emailKind) {

        /**
         * El tipo de correo se deduce del origen; la alerta de severidad alta lo declara aparte (R11). Los avisos de F5 sobre la
         * reserva o inscripción propia son transaccionales (DPR-094).
         */
        NewNotification(UUID spaceId, String sourceKind, UUID sourceId, UUID alertId, UUID recipientId, UUID ruleId, String stage,
                        String channel, String state, Instant nextAttemptAt, String template, String payload) {
            this(spaceId, sourceKind, sourceId, alertId, recipientId, ruleId, stage, channel, state, nextAttemptAt, template, payload,
                    kindOf(sourceKind));
        }

        private static EmailKind kindOf(String sourceKind) {
            return switch (sourceKind) {
                case "closure", "reservation", "reservation_event", "waitlist_offer", "reservation_released", "series_conflict",
                     "event_registration" -> EmailKind.RESERVATION;
                case "report" -> EmailKind.REPORT;
                case "daily_ops" -> EmailKind.DAILY_OPS;
                case "reminder" -> EmailKind.REMINDER;
                case "alert", "system" -> EmailKind.ALERT;
                default -> EmailKind.NOTICE;
            };
        }
    }

    /** Correo por enviar, ya reclamado. */
    record Due(UUID id, UUID recipientId, String state, int attempts, Instant createdAt, Instant retryUntil, String payload,
               EmailKind kind, String template, String dedupKey) {
    }

    private final JdbcClient jdbc;

    NotificationStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    static OffsetDateTime utc(Instant t) {
        return t == null ? null : t.atOffset(ZoneOffset.UTC);
    }

    /** Inserta el aviso; falso si ya existía uno del mismo origen para esa persona y canal. */
    boolean insert(NewNotification n, Instant now) {
        boolean platform = "platform".equals(n.channel());
        return jdbc.sql("""
                INSERT INTO notification (notification_id, space_id, source_kind, source_id, alert_id, recipient_id, recipient_rule_id,
                                          stage, channel, state, next_attempt_at, template_code, payload, sent_at, created_at,
                                          email_kind, priority)
                VALUES (:id, :space, :kind, :source, :alert, :recipient, :rule, :stage, :channel, :state, :next, :tpl,
                        CAST(:payload AS jsonb), :sent, :now, :emailKind, :priority)
                ON CONFLICT DO NOTHING
                """).param("id", UUID.randomUUID()).param("space", n.spaceId()).param("kind", n.sourceKind()).param("source", n.sourceId())
                .param("alert", n.alertId()).param("recipient", n.recipientId()).param("rule", n.ruleId()).param("stage", n.stage())
                .param("channel", n.channel()).param("state", n.state()).param("next", utc(n.nextAttemptAt())).param("tpl", n.template())
                .param("payload", n.payload()).param("sent", platform ? utc(now) : null).param("now", utc(now)).param("emailKind", n.emailKind().code())
                .param("priority", n.emailKind().priority()).update() == 1;
    }

    /** Reclama correos vencidos (pendientes, en espera por presupuesto o con el envío interrumpido) sin bloquear a otra réplica. */
    List<Due> claimDue(Instant now, int limit) {
        return jdbc.sql("""
                SELECT notification_id, recipient_id, state, attempts, created_at, retry_until, payload::text, email_kind, template_code,
                       source_kind || '|' || source_id || '|' || recipient_id || '|' || channel
                  FROM notification
                 WHERE channel = 'email' AND state IN ('pending', 'pending_budget', 'sending') AND next_attempt_at <= :now
                 ORDER BY COALESCE(priority, 4), next_attempt_at, recipient_id, created_at
                 LIMIT :limit
                 FOR UPDATE SKIP LOCKED
                """).param("now", utc(now)).param("limit", limit)
                .query((rs, n) -> new Due(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getInt(4),
                        rs.getObject(5, OffsetDateTime.class).toInstant(), instant(rs.getObject(6, OffsetDateTime.class)), rs.getString(7),
                        EmailKind.fromCode(rs.getString(8)).orElse(EmailKind.NOTICE), rs.getString(9), rs.getString(10)))
                .list();
    }

    private static Instant instant(OffsetDateTime t) {
        return t == null ? null : t.toInstant();
    }

    /** Reserva una unidad del día (día civil de Lima) de forma atómica; falso si el tope ya se alcanzó (ADR-0016). */
    boolean consumeBudget(LocalDate day, int dailyLimit) {
        return jdbc.sql("""
                INSERT INTO notification_email_budget (day, daily_limit, used) VALUES (:day, :limit, 1)
                ON CONFLICT (day) DO UPDATE SET used = notification_email_budget.used + 1, updated_at = now()
                 WHERE notification_email_budget.used < notification_email_budget.daily_limit
                RETURNING used
                """).param("day", day).param("limit", dailyLimit).query(Integer.class).optional().isPresent();
    }

    void markSending(List<UUID> ids, UUID digestId, Instant lease) {
        jdbc.sql("""
                UPDATE notification SET state = 'sending', attempts = LEAST(attempts + 1, 3), digest_id = :digest, next_attempt_at = :lease
                 WHERE notification_id IN (:ids)
                """).param("digest", digestId).param("lease", utc(lease)).param("ids", ids).update();
    }

    void markPendingBudget(List<UUID> ids, Instant next, Instant retryUntil) {
        jdbc.sql("""
                UPDATE notification SET state = 'pending_budget', next_attempt_at = :next, retry_until = COALESCE(retry_until, :until),
                       last_error = 'Presupuesto diario de correo agotado'
                 WHERE notification_id IN (:ids)
                """).param("next", utc(next)).param("until", utc(retryUntil)).param("ids", ids).update();
    }

    void markSent(List<UUID> ids, Instant now) {
        jdbc.sql("UPDATE notification SET state = 'sent', sent_at = :now, last_error = NULL WHERE notification_id IN (:ids)")
                .param("now", utc(now)).param("ids", ids).update();
    }

    void markRetry(List<UUID> ids, Instant next, String error) {
        jdbc.sql("UPDATE notification SET state = 'pending', next_attempt_at = :next, last_error = :err WHERE notification_id IN (:ids)")
                .param("next", utc(next)).param("err", error).param("ids", ids).update();
    }

    /**
     * Devuelve a la cola un lote que no llegó a enviarse: deshace el intento de {@link #markSending} y la unidad reservada del día,
     * porque el proveedor nunca recibió el mensaje.
     */
    void releaseUnsent(List<UUID> ids, LocalDate day, Instant next, String error) {
        jdbc.sql("""
                UPDATE notification SET state = 'pending', attempts = GREATEST(attempts - 1, 0), next_attempt_at = :next, last_error = :err
                 WHERE notification_id IN (:ids) AND state = 'sending'
                """).param("next", utc(next)).param("err", error).param("ids", ids).update();
        jdbc.sql("UPDATE notification_email_budget SET used = GREATEST(used - 1, 0), updated_at = now() WHERE day = ?").param(day).update();
    }

    void markFailed(List<UUID> ids, String error) {
        jdbc.sql("UPDATE notification SET state = 'failed', last_error = :err WHERE notification_id IN (:ids)")
                .param("err", error).param("ids", ids).update();
    }

    /** Tope y consumo del día; sin fila, el tope configurado y cero. */
    int[] budget(LocalDate day, int defaultLimit) {
        return jdbc.sql("SELECT daily_limit, used FROM notification_email_budget WHERE day = ?").param(day)
                .query((rs, n) -> new int[] {rs.getInt(1), rs.getInt(2)}).optional().orElse(new int[] {defaultLimit, 0});
    }

    long pendingBudgetCount() {
        return jdbc.sql("SELECT count(*) FROM notification WHERE state = 'pending_budget'").query(Long.class).single();
    }

    /** Canal preferido vigente; sin fila rige la plataforma (DLT-015). */
    String preferredChannel(UUID userId) {
        return jdbc.sql("SELECT preferred_channel FROM channel_preference WHERE app_user_id = ?").param(userId).query(String.class)
                .optional().orElse("platform");
    }

    /** Decisión vigente de consentimiento para un canal: la más reciente (FE-30). */
    Optional<Boolean> consent(UUID userId, String channel) {
        return jdbc.sql("""
                SELECT granted FROM notification_consent WHERE app_user_id = ? AND channel = ?
                 ORDER BY decided_at DESC, notification_consent_id DESC LIMIT 1
                """).param(userId).param(channel).query(Boolean.class).optional();
    }

    /** Guarda el identificador del proveedor para consultar después la entrega (R7). */
    void providerMessage(List<UUID> ids, String providerMessageId) {
        jdbc.sql("UPDATE notification SET provider_message_id = :p WHERE notification_id IN (:ids)")
                .param("p", providerMessageId).param("ids", ids).update();
    }

    /** Cancela correos que ya no deben salir (interruptor apagado o tipo desactivado). */
    void markCancelled(List<UUID> ids, String reason) {
        jdbc.sql("UPDATE notification SET state = 'cancelled', last_error = :r WHERE notification_id IN (:ids)")
                .param("r", reason).param("ids", ids).update();
    }
}
