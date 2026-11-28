package pe.edu.pucp.tesis.spazia.notification.internal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.notification.NotificationChannel;

/**
 * Tareas periódicas del correo: estado de entrega a los 30 minutos y a las 24 horas del envío (SPEC-021 R7) y purga a 180 días del
 * registro de bajas (ADR-0020).
 */
@Component
class NotificationMaintenance {

    private static final int BATCH = 50;

    private record Sent(UUID id, String providerMessageId) {
    }

    private final JdbcClient jdbc;
    private final NotificationChannel email;
    private final EmailPreferences preferences;
    private final Clock clock;

    NotificationMaintenance(JdbcClient jdbc, NotificationChannel email, EmailPreferences preferences, Clock clock) {
        this.jdbc = jdbc;
        this.email = email;
        this.preferences = preferences;
        this.clock = clock;
    }

    @Scheduled(fixedDelayString = "${spazia.notification.delivery-poll-ms:300000}",
            initialDelayString = "${spazia.notification.delivery-poll-ms:300000}")
    void pollTick() {
        pollDelivery(clock.instant());
    }

    @Scheduled(cron = "${spazia.notification.token-purge-cron:0 41 3 * * *}", zone = "America/Lima")
    void purge() {
        preferences.purgeTokenUses(clock.instant());
    }

    /** Dos consultas por correo; sin respuesta del proveedor el estado queda nulo (no se inventa una entrega). */
    int pollDelivery(Instant now) {
        List<Sent> due = jdbc.sql("""
                        SELECT notification_id, provider_message_id FROM notification
                         WHERE channel = 'email' AND state = 'sent' AND provider_message_id IS NOT NULL
                           AND (delivery_status IS NULL OR delivery_status IN ('pending', 'unknown'))
                           AND ((delivery_checked_at IS NULL AND sent_at <= :soon)
                             OR (sent_at <= :late AND delivery_checked_at < sent_at + interval '24 hours'))
                         ORDER BY sent_at LIMIT :n
                        """)
                .param("soon", at(now.minus(Duration.ofMinutes(30)))).param("late", at(now.minus(Duration.ofHours(24))))
                .param("n", BATCH)
                .query((rs, i) -> new Sent(rs.getObject(1, UUID.class), rs.getString(2))).list();
        for (Sent s : due) {
            String status = email.deliveryStatus(s.providerMessageId()).map(d -> d.name().toLowerCase(java.util.Locale.ROOT))
                    .orElse(null);
            jdbc.sql("UPDATE notification SET delivery_status = COALESCE(?, delivery_status), delivery_checked_at = ? "
                    + "WHERE notification_id = ?").param(status).param(at(now)).param(s.id()).update();
        }
        return due.size();
    }

    private static OffsetDateTime at(Instant t) {
        return NotificationStore.utc(t);
    }
}
