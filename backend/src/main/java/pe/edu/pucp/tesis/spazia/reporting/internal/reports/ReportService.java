package pe.edu.pucp.tesis.spazia.reporting.internal.reports;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.reporting.ReportReady;

/**
 * Ciclo de un reporte (FE-73, F-05): en cola, en curso, listo o fallido. El archivo se sube al depósito y, en la misma transacción que
 * lo marca listo, se publica {@link ReportReady}: el registro de publicaciones es la marca durable previa al envío, así una caída
 * después de marcar no pierde el aviso y una repetición no lo duplica. La descarga firma una URL de vida corta.
 */
@Service
class ReportService {

    static final List<String> ALL_SECTIONS = List.copyOf(ReportContent.TITLES.keySet());

    /** URL firmada y su vencimiento. */
    record Download(String url, Instant expiresAt) {
    }

    private final ReportStore store;
    private final ReportContent content;
    private final ReportStorage storage;
    private final TransactionTemplate tx;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final String prefix;
    private final Duration ttl;

    ReportService(ReportStore store, ReportContent content, ReportStorage storage, TransactionTemplate tx,
                  ApplicationEventPublisher events, Clock clock, @Value("${spazia.reports.prefix:reports/}") String prefix,
                  @Value("${spazia.reports.download-ttl-minutes:15}") long ttlMinutes) {
        this.store = store;
        this.content = content;
        this.storage = storage;
        this.tx = tx;
        this.events = events;
        this.clock = clock;
        this.prefix = prefix;
        this.ttl = Duration.ofMinutes(ttlMinutes);
    }

    /** Plazo de un reclamo: pasado este tiempo en curso, el reporte a pedido se da por perdido (SR-04). */
    private static final Duration CLAIM_LEASE = Duration.ofMinutes(15);

    /** Reporte a pedido: queda en cola y lo genera el trabajador. */
    ReportStore.Report request(UUID space, String kind, LocalDate from, LocalDate to, String format, List<String> sections, UUID actor) {
        ReportStore.Report r = new ReportStore.Report(UUID.randomUUID(), space, kind, from, to, format, ordered(sections), "queued",
                null, "user", actor, clock.instant(), null);
        store.insert(r);
        return r;
    }

    /**
     * Reporte de una ejecución programada, idempotente por {@code task_run}: si ya está listo no se vuelve a generar ni a avisar; si
     * quedó en cola o fallido, se genera de nuevo sobre la misma fila. Una falla se propaga para que el planificador reintente.
     */
    ReportStore.Report forTaskRun(UUID taskRunId, UUID space, String kind, LocalDate from, LocalDate to, String format,
                                  List<String> sections) throws Exception {
        Optional<ReportStore.Report> existing = store.byTaskRun(taskRunId);
        if (existing.isPresent() && "ready".equals(existing.get().status())) {
            return existing.get();
        }
        ReportStore.Report r = existing.orElseGet(() -> {
            ReportStore.Report fresh = new ReportStore.Report(UUID.randomUUID(), space, kind, from, to, format, ordered(sections),
                    "running", null, "task", taskRunId, clock.instant(), null);
            // Si otra réplica lo creó primero, el índice único lo impide y se relee la fila ganadora (SR-03).
            return store.insertForTask(fresh) ? fresh : store.byTaskRun(taskRunId).orElseThrow();
        });
        if ("ready".equals(r.status())) {
            return r;
        }
        return generate(r);
    }

    /** Genera, sube y marca listo publicando el aviso; si falla, queda fallido y la excepción sigue. */
    ReportStore.Report generate(ReportStore.Report r) throws Exception {
        try {
            byte[] file = ReportRenderer.render(content.build(r), r.format());
            String key = prefix + r.spaceId() + "/" + r.id() + "." + r.format();
            storage.put(key, file, ReportRenderer.contentType(r.format()));
            Instant now = clock.instant();
            tx.executeWithoutResult(s -> {
                if (!store.ready(r.id(), key, now)) {
                    return;
                }
                events.publishEvent(new ReportReady(r.spaceId(), r.id(), r.kind(), r.periodStart(), r.periodEnd(), r.format(),
                        r.originKind(), "task".equals(r.originKind()) ? r.originId() : null, downloadPath(r.spaceId(), r.id())));
            });
            return store.find(r.spaceId(), r.id()).orElseThrow();
        } catch (Exception e) {
            store.failed(r.id(), clock.instant());
            throw e;
        }
    }

    /** Genera el siguiente reporte en cola; falso si no había. */
    boolean generateNext() {
        Instant now = clock.instant();
        Optional<ReportStore.Report> next = tx.execute(s -> {
            store.failStaleRunning(now.minus(CLAIM_LEASE), now);
            return store.claimQueued();
        });
        if (next == null || next.isEmpty()) {
            return false;
        }
        try {
            generate(next.get());
        } catch (Exception e) {
            // Queda fallido en la fila; quien lo pidió lo ve en el listado y puede pedirlo de nuevo.
            return true;
        }
        return true;
    }

    Optional<Download> download(ReportStore.Report r) {
        if (!"ready".equals(r.status()) || r.objectKey() == null) {
            return Optional.empty();
        }
        Instant expires = clock.instant().plus(ttl);
        return Optional.of(new Download(storage.presignGet(r.objectKey(), ttl), expires));
    }

    static String downloadPath(UUID space, UUID report) {
        return "/api/v1/spaces/" + space + "/reports/" + report + "/download";
    }

    private static List<String> ordered(List<String> sections) {
        return sections == null || sections.isEmpty() ? ALL_SECTIONS : ALL_SECTIONS.stream().filter(sections::contains).toList();
    }
}
