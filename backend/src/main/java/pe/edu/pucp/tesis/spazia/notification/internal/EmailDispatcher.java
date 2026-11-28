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
import org.springframework.beans.factory.ObjectProvider;
import pe.edu.pucp.tesis.spazia.identity.FeatureSwitch;
import pe.edu.pucp.tesis.spazia.identity.FeatureSwitches;
import pe.edu.pucp.tesis.spazia.notification.internal.email.EmailKind;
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
    private static final Duration COMPOSE_RETRY = Duration.ofMinutes(5);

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
    private final EmailPreferences preferences;
    private final EmailEnvelopes mail;
    private final ObjectProvider<FeatureSwitches> switches;

    EmailDispatcher(NotificationStore store, RecipientQueries recipients, NotificationChannel email, PlatformTransactionManager transactions,
                    Clock clock, @Value("${spazia.notification.email.daily-budget:80}") int dailyLimit,
                    @Value("${spazia.notification.email.retry-window-hours:24}") int windowHours,
                    @Value("${spazia.notification.email.max-attempts:3}") int maxAttempts,
                    EmailPreferences preferences, EmailEnvelopes mail, ObjectProvider<FeatureSwitches> switches) {
        this.store = store;
        this.recipients = recipients;
        this.email = email;
        this.tx = new TransactionTemplate(transactions);
        this.clock = clock;
        this.dailyLimit = dailyLimit;
        this.window = Duration.ofHours(windowHours);
        this.maxAttempts = Math.min(maxAttempts, 3);
        this.preferences = preferences;
        this.mail = mail;
        this.switches = switches;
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
                    switch (deliver(b, now)) {
                        case SENT -> sent += b.ids().size();
                        case FAILED -> failed += b.ids().size();
                        case RETRY -> retried += b.ids().size();
                    }
                }
            }
        }
        return new Pass(sent, waiting, retried, failed);
    }

    private enum Kind { SEND, WAIT, EXPIRED }

    private enum Outcome { SENT, RETRY, FAILED }

    private record Batch(Kind kind, List<UUID> ids, String to, int attempts, List<NotificationStore.Due> items, UUID recipient) {

        static Batch closed(Kind kind, List<UUID> ids, int attempts) {
            return new Batch(kind, ids, null, attempts, List.of(), null);
        }
    }

    private record Group(UUID recipient, EmailKind kind) {
    }

    private List<Batch> claim(Instant now, int limit) {
        Map<Group, List<NotificationStore.Due>> groups = new LinkedHashMap<>();
        for (NotificationStore.Due d : store.claimDue(now, BATCH)) {
            groups.computeIfAbsent(new Group(d.recipientId(), d.kind()), k -> new ArrayList<>()).add(d);
        }
        LocalDate day = now.atZone(LIMA).toLocalDate();
        List<Batch> out = new ArrayList<>();
        FeatureSwitches flags = switches.getIfAvailable();
        boolean emailOn = flags == null || flags.isEnabled(FeatureSwitch.EMAIL);
        groups.forEach((group, items) -> claimGroup(group, items, emailOn, day, now, limit, out));
        return out;
    }

    private void claimGroup(Group group, List<NotificationStore.Due> items, boolean emailOn, LocalDate day, Instant now, int limit,
                            List<Batch> out) {
        List<UUID> live = new ArrayList<>();
        List<UUID> expired = new ArrayList<>();
        int attempts = 0;
        for (NotificationStore.Due d : items) {
            boolean exhausted = !"pending_budget".equals(d.state()) && d.attempts() >= maxAttempts;
            (!now.isBefore(deadline(d)) || exhausted ? expired : live).add(d.id());
            attempts = Math.max(attempts, d.attempts());
        }
        if (!expired.isEmpty()) {
            store.markFailed(expired, "Sin entrega por correo dentro de 24 h; el aviso sigue en la plataforma");
            out.add(Batch.closed(Kind.EXPIRED, expired, attempts));
        }
        if (live.isEmpty()) {
            return;
        }
        if (!emailOn) {
            store.markCancelled(live, "channel_disabled");
            return;
        }
        if (group.kind().configurable() && !preferences.enabled(group.recipient(), group.kind())) {
            store.markCancelled(live, "kind_disabled");
            return;
        }
        Optional<String> to = recipients.email(group.recipient());
        if (!store.consent(group.recipient(), "email").orElse(false)) {
            store.markFailed(live, "La persona retiró su consentimiento para los avisos por correo");
            out.add(Batch.closed(Kind.EXPIRED, live, attempts));
        } else if (to.isEmpty()) {
            store.markFailed(live, "La persona ya no tiene una cuenta activa");
            out.add(Batch.closed(Kind.EXPIRED, live, attempts));
        } else if (!store.consumeBudget(day, limit)) {
            Instant tomorrow = day.plusDays(1).atStartOfDay(LIMA).toInstant();
            Instant until = items.stream().map(this::deadline).min(Instant::compareTo).orElse(now);
            store.markPendingBudget(live, tomorrow.isBefore(until) ? tomorrow : until, until);
            out.add(Batch.closed(Kind.WAIT, live, attempts));
        } else {
            store.markSending(live, UUID.randomUUID(), now.plus(LEASE));
            out.add(new Batch(Kind.SEND, live, to.get(), attempts + 1,
                    items.stream().filter(d -> live.contains(d.id())).toList(), group.recipient()));
        }
    }

    private Instant deadline(NotificationStore.Due d) {
        return d.retryUntil() != null ? d.retryUntil() : d.createdAt().plus(window);
    }

    /**
     * Arma y envía un lote. Cualquier fallo queda en ese lote: si ni siquiera se pudo armar el mensaje (compositor o clave de SSM),
     * devuelve la unidad del presupuesto y el intento, y espera; si el envío falló, reintenta con espera exponencial o marca la falla.
     * El motivo guardado es genérico: nunca lleva el mensaje de la excepción, que podría traer datos personales.
     */
    private Outcome deliver(Batch b, Instant now) {
        NotificationChannel.Envelope envelope;
        try {
            envelope = mail.envelope(b.to(), b.recipient(), b.items(), now);
        } catch (RuntimeException ex) {
            LOG.warn("notification.dispatch compose_failed error={}", ex.getClass().getSimpleName());
            LocalDate day = now.atZone(LIMA).toLocalDate();
            tx.executeWithoutResult(s -> store.releaseUnsent(b.ids(), day, now.plus(COMPOSE_RETRY),
                    "No se pudo preparar el correo; se reintentará"));
            return Outcome.RETRY;
        }
        try {
            pace();
            NotificationChannel.SendResult result = email.send(envelope);
            store.markSent(b.ids(), now);
            if (result != null && result.providerMessageId() != null) {
                store.providerMessage(b.ids(), result.providerMessageId());
            }
            return Outcome.SENT;
        } catch (RuntimeException ex) {
            String reason = ex instanceof NotificationChannel.DeliveryFailed ? ex.getMessage() : "Error inesperado al enviar el correo";
            if (b.attempts() >= maxAttempts) {
                store.markFailed(b.ids(), reason);
                return Outcome.FAILED;
            }
            store.markRetry(b.ids(), now.plus(Duration.ofMinutes(1L << b.attempts())), reason);
            return Outcome.RETRY;
        }
    }

    /** Como máximo 10 envíos por segundo, el límite del proveedor (R18). */
    private static void pace() {
        try {
            Thread.sleep(100);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new NotificationChannel.DeliveryFailed("Envío interrumpido", e);
        }
    }
}
