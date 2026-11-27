package pe.edu.pucp.tesis.spazia.notification.internal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.notification.NotificationChannel;

/**
 * Cola de salida del correo (D-17, CP-11, CP-37, ADR-0016). Reclama los correos vencidos, agrupa los de una persona (de uno o varios
 * espacios) en un solo mensaje con {@code digest_id}, reserva una unidad del presupuesto diario y envía fuera de la transacción. Sin
 * presupuesto, los avisos quedan {@code pending_budget} hasta el día siguiente; con el proveedor caído, hasta 3 intentos con espera
 * exponencial. Nada se reintenta más allá de 24 h desde su creación: el aviso sigue en la plataforma (INV-10).
 */
@Component
class EmailDispatcher {

    private static final Logger LOG = LoggerFactory.getLogger(EmailDispatcher.class);
    private static final ZoneId LIMA = ZoneId.of("America/Lima");
    private static final Duration LEASE = Duration.ofMinutes(10);
    private static final int BATCH = 200;

    /** Resultado de una pasada, para el registro y las pruebas. */
    record Pass(int sent, int waitingBudget, int retried, int failed) {
    }

    private final NotificationStore store;
    private final RecipientQueries recipients;
    private final NotificationChannel email;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final int dailyLimit;
    private final Duration window;
    private final int maxAttempts;
    private final String link;

    EmailDispatcher(NotificationStore store, RecipientQueries recipients, NotificationChannel email, PlatformTransactionManager transactions,
                    Clock clock, @Value("${spazia.notification.email.daily-budget:80}") int dailyLimit,
                    @Value("${spazia.notification.email.retry-window-hours:24}") int windowHours,
                    @Value("${spazia.notification.email.max-attempts:3}") int maxAttempts,
                    @Value("${spazia.security.allowed-origin:http://localhost:5173}") String origin) {
        this.store = store;
        this.recipients = recipients;
        this.email = email;
        this.tx = new TransactionTemplate(transactions);
        this.clock = clock;
        this.dailyLimit = dailyLimit;
        this.window = Duration.ofHours(windowHours);
        this.maxAttempts = Math.min(maxAttempts, 3);
        this.link = origin.replaceAll("/+$", "") + "/notificaciones";
    }

    @Scheduled(fixedDelayString = "${spazia.notification.dispatch-interval-ms:30000}",
            initialDelayString = "${spazia.notification.dispatch-interval-ms:30000}")
    void tick() {
        Pass p = dispatch(clock.instant(), dailyLimit);
        if (p.sent() + p.waitingBudget() + p.retried() + p.failed() > 0) {
            LOG.info("notification.dispatch sent={} pending_budget={} retried={} failed={}", p.sent(), p.waitingBudget(), p.retried(),
                    p.failed());
        }
    }

    /** Una pasada con el instante y el tope dados (reloj inyectable). */
    Pass dispatch(Instant now, int limit) {
        List<Batch> batches = tx.execute(s -> claim(now, limit));
        int sent = 0;
        int retried = 0;
        int failed = 0;
        int waiting = 0;
        for (Batch b : batches == null ? List.<Batch>of() : batches) {
            switch (b.kind()) {
                case WAIT -> waiting += b.ids().size();
                case EXPIRED -> failed += b.ids().size();
                case SEND -> {
                    if (deliver(b, now)) {
                        sent += b.ids().size();
                    } else if (b.attempts() >= maxAttempts) {
                        failed += b.ids().size();
                    } else {
                        retried += b.ids().size();
                    }
                }
            }
        }
        return new Pass(sent, waiting, retried, failed);
    }

    private enum Kind { SEND, WAIT, EXPIRED }

    private record Batch(Kind kind, List<UUID> ids, String to, int count, int attempts) {
    }

    private List<Batch> claim(Instant now, int limit) {
        Map<UUID, List<NotificationStore.Due>> byPerson = new LinkedHashMap<>();
        for (NotificationStore.Due d : store.claimDue(now, BATCH)) {
            byPerson.computeIfAbsent(d.recipientId(), k -> new ArrayList<>()).add(d);
        }
        LocalDate day = now.atZone(LIMA).toLocalDate();
        List<Batch> out = new ArrayList<>();
        for (Map.Entry<UUID, List<NotificationStore.Due>> e : byPerson.entrySet()) {
            List<UUID> live = new ArrayList<>();
            List<UUID> expired = new ArrayList<>();
            int attempts = 0;
            for (NotificationStore.Due d : e.getValue()) {
                Instant deadline = d.retryUntil() != null ? d.retryUntil() : d.createdAt().plus(window);
                boolean exhausted = !"pending_budget".equals(d.state()) && d.attempts() >= maxAttempts;
                (!now.isBefore(deadline) || exhausted ? expired : live).add(d.id());
                attempts = Math.max(attempts, d.attempts());
            }
            if (!expired.isEmpty()) {
                store.markFailed(expired, "Sin entrega por correo dentro de 24 h; el aviso sigue en la plataforma");
                out.add(new Batch(Kind.EXPIRED, expired, null, 0, attempts));
            }
            if (live.isEmpty()) {
                continue;
            }
            Optional<String> to = recipients.email(e.getKey());
            if (!store.consent(e.getKey(), "email").orElse(false)) {
                store.markFailed(live, "La persona retiró su consentimiento para los avisos por correo");
                out.add(new Batch(Kind.EXPIRED, live, null, 0, attempts));
            } else if (to.isEmpty()) {
                store.markFailed(live, "La persona ya no tiene una cuenta activa");
                out.add(new Batch(Kind.EXPIRED, live, null, 0, attempts));
            } else if (!store.consumeBudget(day, limit)) {
                Instant tomorrow = day.plusDays(1).atStartOfDay(LIMA).toInstant();
                Instant until = e.getValue().stream().map(d -> d.retryUntil() != null ? d.retryUntil() : d.createdAt().plus(window))
                        .min(Instant::compareTo).orElse(now);
                store.markPendingBudget(live, tomorrow.isBefore(until) ? tomorrow : until, until);
                out.add(new Batch(Kind.WAIT, live, null, 0, attempts));
            } else {
                store.markSending(live, UUID.randomUUID(), now.plus(LEASE));
                out.add(new Batch(Kind.SEND, live, to.get(), live.size(), attempts + 1));
            }
        }
        return out;
    }

    private boolean deliver(Batch b, Instant now) {
        String subject = b.count() == 1 ? "Spazia: tienes un aviso nuevo" : "Spazia: tienes " + b.count() + " avisos nuevos";
        String text = "Tienes avisos nuevos en la plataforma. Revísalos aquí: " + link
                + "\n\nRecibes este correo porque aceptaste los avisos por correo. Puedes cambiarlo en tus preferencias.";
        try {
            email.send(new NotificationChannel.Message(b.to(), subject, text));
            store.markSent(b.ids(), now);
            return true;
        } catch (NotificationChannel.DeliveryFailed ex) {
            if (b.attempts() >= maxAttempts) {
                store.markFailed(b.ids(), ex.getMessage());
            } else {
                store.markRetry(b.ids(), now.plus(Duration.ofMinutes(1L << b.attempts())), ex.getMessage());
            }
            return false;
        }
    }
}
