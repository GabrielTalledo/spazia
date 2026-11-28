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
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.reporting.ReportReady;

/**
 * Ciclo de un reporte (FE-73, F-05): en cola, en curso, listo o fallido. El archivo se sube al depósito y, en la misma transacción que
 * lo marca listo, se publica {@link ReportReady}: el registro de publicaciones es la marca durable previa al envío, así una caída
 * después de marcar no pierde el aviso y una repetición no lo duplica. La descarga firma una URL de vida corta.
 */
@Service
public class ReportService {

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
    private final JdbcClient jdbc;

    ReportService(ReportStore store, ReportContent content, ReportStorage storage, TransactionTemplate tx,
                  ApplicationEventPublisher events, Clock clock, JdbcClient jdbc, @Value("${spazia.reports.prefix:reports/}") String prefix,
                  @Value("${spazia.reports.download-ttl-minutes:15}") long ttlMinutes) {
        this.jdbc = jdbc;
        this.store = store;
        this.content = content;
        this.storage = storage;
        this.tx = tx;
        this.events = events;
        this.clock = clock;
        this.prefix = prefix;
        this.ttl = Duration.ofMinutes(Math.max(1, Math.min(ttlMinutes, 15)));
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

    /** URL firmada con descarga forzada y nombre legible (SR-12); la vigencia nunca pasa de 15 minutos. */
    Optional<Download> download(ReportStore.Report r) {
        if (!"ready".equals(r.status()) || r.objectKey() == null) {
            return Optional.empty();
        }
        Instant expires = clock.instant().plus(ttl);
        String name = jdbc.sql("SELECT name FROM space WHERE space_id = :s").param("s", r.spaceId()).query(String.class).optional()
                .orElse("espacio");
        String disposition = "attachment; filename=\"" + fileName(r, name) + "\"";
        return Optional.of(new Download(storage.presignGet(r.objectKey(), ttl, disposition, ReportRenderer.contentType(r.format())),
                expires));
    }

    /**
     * Regenera el archivo con el resumen publicado como primera sección y avisa de nuevo (SPEC-020 R7); los consumidores de
     * {@link ReportReady} son idempotentes por reporte. Sobrescribe el mismo objeto del depósito.
     */
    public void republishWithSummary(UUID spaceId, UUID reportId, List<String> paragraphs) throws java.io.IOException {
        ReportStore.Report r = store.find(spaceId, reportId).orElseThrow();
        if (r.objectKey() == null) {
            return;
        }
        byte[] file = ReportRenderer.render(content.build(r).withSummary(paragraphs), r.format());
        storage.put(r.objectKey(), file, ReportRenderer.contentType(r.format()));
        tx.executeWithoutResult(s -> events.publishEvent(new ReportReady(r.spaceId(), r.id(), r.kind(), r.periodStart(), r.periodEnd(),
                r.format(), r.originKind(), "task".equals(r.originKind()) ? r.originId() : null, downloadPath(r.spaceId(), r.id()))));
    }

    /** Nombre de archivo legible y seguro en un encabezado: sin tildes, comillas ni separadores de ruta. */
    static String fileName(ReportStore.Report r, String spaceName) {
        String kind = switch (r.kind()) {
            case "daily" -> "Reporte diario";
            case "weekly" -> "Reporte semanal";
            case "monthly" -> "Reporte mensual";
            case "bulletin" -> "Boletin";
            default -> "Reporte";
        };
        String raw = kind + " - " + spaceName + " - " + r.periodStart() + " a " + r.periodEnd();
        String ascii = java.text.Normalizer.normalize(raw, java.text.Normalizer.Form.NFD).replaceAll("\\p{M}", "")
                .replaceAll("[^A-Za-z0-9 ._()-]", "_");
        return ascii + "." + r.format();
    }

    static String downloadPath(UUID space, UUID report) {
        return "/api/v1/spaces/" + space + "/reports/" + report + "/download";
    }

    private static List<String> ordered(List<String> sections) {
        return sections == null || sections.isEmpty() ? ALL_SECTIONS : ALL_SECTIONS.stream().filter(sections::contains).toList();
    }
}
