package pe.edu.pucp.tesis.spazia.reporting.internal.summary;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.math.BigDecimal;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.reporting.Fact;
import pe.edu.pucp.tesis.spazia.reporting.Insights;
import pe.edu.pucp.tesis.spazia.reporting.Narration;
import pe.edu.pucp.tesis.spazia.reporting.NarrationRequest;
import pe.edu.pucp.tesis.spazia.reporting.ReportNarrator;
import pe.edu.pucp.tesis.spazia.reporting.internal.reports.ReportService;
import pe.edu.pucp.tesis.spazia.reporting.internal.reports.ReportStore;
import pe.edu.pucp.tesis.spazia.shared.AuditRequested;

/**
 * Resumen de un reporte con cifras verificadas (FE-115, DLT-019, SPEC-020 R4 a R8): recalcula los hechos, pide la narración al puerto
 * y guarda el borrador; si alguna cifra no coincide con los hechos queda {@code blocked} y no puede publicarse. Sin narrador o con la
 * IA apagada el reporte sigue completo sin resumen (INV-09).
 */
@Service
class SummaryService {

    static final ZoneId LIMA = ZoneId.of("America/Lima");
    static final Set<String> KINDS = Set.of("weekly", "monthly", "custom", "bulletin");
    static final int MAX_FORCED_PER_DAY = 3;

    /** Resultado: {@code status} 200 con {@code body}, o el error con su {@code code} (y {@code retryAfter} en 429). */
    record Outcome(int status, String code, Map<String, Object> body, Instant retryAfter) {

        static Outcome ok(Map<String, Object> body) {
            return new Outcome(200, null, body, null);
        }

        static Outcome error(int status, String code) {
            return new Outcome(status, code, null, null);
        }
    }

    private final ReportStore reports;
    private final ReportFacts facts;
    private final SummaryStore store;
    private final ObjectProvider<ReportNarrator> narrator;
    private final ReportService reportService;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate tx;
    private final Clock clock;

    SummaryService(ReportStore reports, ReportFacts facts, SummaryStore store, ObjectProvider<ReportNarrator> narrator,
                   ReportService reportService, ApplicationEventPublisher events, TransactionTemplate tx, Clock clock) {
        this.reports = reports;
        this.facts = facts;
        this.store = store;
        this.narrator = narrator;
        this.reportService = reportService;
        this.events = events;
        this.tx = tx;
        this.clock = clock;
    }

    /** Resumen vigente del reporte; vacío si el reporte o su resumen no existen. */
    Optional<Map<String, Object>> get(UUID spaceId, UUID reportId) {
        Optional<ReportStore.Report> report = reports.find(spaceId, reportId);
        if (report.isEmpty()) {
            return Optional.empty();
        }
        return store.find(reportId).map(row -> view(row, !facts.of(report.get()).hash().equals(row.contentHash()), row.cached()));
    }

    /** Lectura por reglas (FE-115): sin modelo, sin costo y sin guardar; disponible con la IA apagada (INV-09). */
    Outcome rules(UUID spaceId, UUID reportId) {
        Optional<ReportStore.Report> found = reports.find(spaceId, reportId);
        if (found.isEmpty()) {
            return Outcome.error(404, null);
        }
        if (!KINDS.contains(found.get().kind())) {
            return Outcome.error(409, "report_kind_not_supported");
        }
        if (!"ready".equals(found.get().status())) {
            return Outcome.error(409, "report_not_ready");
        }
        ReportFacts.Snapshot snapshot = facts.of(found.get());
        return Outcome.ok(insightSet(TemplateInsights.of(snapshot.facts()), snapshot.facts()));
    }

    Outcome generate(UUID spaceId, UUID reportId, UUID actor, boolean force) {
        Optional<ReportStore.Report> found = reports.find(spaceId, reportId);
        if (found.isEmpty()) {
            return Outcome.error(404, null);
        }
        ReportStore.Report report = found.get();
        if (!KINDS.contains(report.kind())) {
            return Outcome.error(409, "report_kind_not_supported");
        }
        if (!"ready".equals(report.status())) {
            return Outcome.error(409, "report_not_ready");
        }
        Optional<SummaryStore.Row> existing = store.find(reportId);
        if (existing.isPresent() && "published".equals(existing.get().status())) {
            return Outcome.error(409, "summary_published");
        }
        LocalDate today = LocalDate.now(clock.withZone(LIMA));
        int forcedToday = existing.filter(r -> today.equals(r.regenerationsDay())).map(SummaryStore.Row::regenerationsToday).orElse(0);
        if (force && forcedToday >= MAX_FORCED_PER_DAY) {
            return new Outcome(429, "regeneration_limit", null, today.plusDays(1).atStartOfDay(LIMA).toInstant());
        }
        ReportNarrator port = narrator.getIfAvailable();
        if (port == null) {
            return Outcome.error(409, "ai_disabled");
        }
        ReportFacts.Snapshot snapshot = facts.of(report);
        Narration n = port.narrate(new NarrationRequest(NarrationRequest.NarrationKind.REPORT_SUMMARY, spaceId, actor, snapshot.hash(),
                snapshot.facts(), report.periodStart(), report.periodEnd(), force));
        switch (n.status()) {
            case AI_DISABLED -> {
                return Outcome.error(409, "ai_disabled");
            }
            case AI_UNAVAILABLE -> {
                return Outcome.error(409, "ai_unavailable");
            }
            case BUDGET_EXHAUSTED -> {
                String code = n.denialCode() == null || n.denialCode().equals("quota_exhausted") ? "budget_exhausted" : n.denialCode();
                return new Outcome(429, code, null, YearMonth.from(today).plusMonths(1).atDay(1).atStartOfDay(LIMA).toInstant());
            }
            default -> {
                // Se guarda abajo.
            }
        }
        Instant now = clock.instant();
        SummaryStore.Row row = new SummaryStore.Row(UUID.randomUUID(), reportId, spaceId, snapshot.hash(),
                n.unverifiedCount() > 0 ? "blocked" : "draft", paragraphs(n, snapshot.facts()), n.unverifiedCount(), n.model(),
                n.promptVersion(), n.cached(), now, null, forcedToday + (force ? 1 : 0), today,
                n.insights().blank() ? Map.of() : insightSet(n.insights(), snapshot.facts()));
        if (!store.save(row, actor, n.costUsd() == null ? BigDecimal.ZERO : n.costUsd(), now)) {
            return Outcome.error(409, "summary_published");
        }
        events.publishEvent(new AuditRequested("report.summary_generated", "report", reportId, spaceId, actor,
                Map.of("status", row.status(), "unverified_count", n.unverifiedCount(), "cached", n.cached())));
        return Outcome.ok(view(store.find(reportId).orElseThrow(), false, n.cached()));
    }

    /**
     * Publicar es atómico (R5, R7): marcar la versión leída, volver a generar el archivo, avisar y auditar ocurren en una sola
     * transacción; si el archivo no se puede generar o subir, el resumen sigue en borrador y se puede reintentar.
     */
    Outcome publish(UUID spaceId, UUID reportId, UUID actor) {
        Optional<ReportStore.Report> found = reports.find(spaceId, reportId);
        Optional<SummaryStore.Row> summary = found.isEmpty() ? Optional.empty() : store.find(reportId);
        if (summary.isEmpty()) {
            return Outcome.error(404, null);
        }
        SummaryStore.Row row = summary.get();
        if ("published".equals(row.status())) {
            return Outcome.error(409, "summary_published");
        }
        if (row.unverifiedCount() > 0 || !"draft".equals(row.status())) {
            return Outcome.error(409, "unverified_figures");
        }
        if (!facts.of(found.get()).hash().equals(row.contentHash())) {
            return Outcome.error(409, "summary_stale");
        }
        List<String> texts = publishedText(row);
        boolean published = Boolean.TRUE.equals(tx.execute(s -> {
            if (!store.publish(reportId, row.id(), actor, clock.instant())) {
                return false;
            }
            republish(spaceId, reportId, texts);
            events.publishEvent(new AuditRequested("report.summary_published", "report", reportId, spaceId, actor,
                    Map.of("content_hash", row.contentHash())));
            return true;
        }));
        return published ? Outcome.ok(view(store.find(reportId).orElseThrow(), false, row.cached())) : Outcome.error(409, "summary_published");
    }

    private void republish(UUID spaceId, UUID reportId, List<String> texts) {
        try {
            reportService.republishWithSummary(spaceId, reportId, texts);
        } catch (IOException e) {
            throw new UncheckedIOException("No se pudo volver a generar el reporte con su resumen.", e);
        }
    }

    private static List<Map<String, Object>> paragraphs(Narration n, List<Fact> facts) {
        Map<String, String> labels = new LinkedHashMap<>();
        facts.forEach(f -> labels.put(f.factId(), f.label()));
        List<Map<String, Object>> out = new ArrayList<>();
        for (Narration.Paragraph p : n.paragraphs()) {
            List<Map<String, Object>> figures = new ArrayList<>();
            for (Narration.Figure f : p.figures()) {
                Map<String, Object> fig = new LinkedHashMap<>();
                fig.put("text", f.text());
                fig.put("start", f.start());
                fig.put("end", f.end());
                fig.put("verified", f.verified());
                fig.put("fact_label", f.factId() == null ? null : labels.get(f.factId()));
                figures.add(fig);
            }
            Map<String, Object> para = new LinkedHashMap<>();
            para.put("text", p.text());
            para.put("figures", figures);
            out.add(para);
        }
        return out;
    }

    /** Forma {@code ReportInsightSet} del contrato: los identificadores de hechos se cambian por sus rótulos legibles. */
    private static Map<String, Object> insightSet(Insights insights, List<Fact> facts) {
        Map<String, String> basis = new LinkedHashMap<>();
        facts.forEach(f -> basis.put(f.factId(), basisOf(f)));
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("findings", points(insights.findings(), basis));
        m.put("conclusions", points(insights.conclusions(), basis));
        m.put("recommendations", points(insights.recommendations(), basis));
        m.put("omitted_count", insights.omittedCount());
        return m;
    }

    private static String basisOf(Fact f) {
        String label = f.label().replace(" (detalle)", "");
        return label.length() > 200 ? label.substring(0, 200) : label;
    }

    private static List<Map<String, Object>> points(List<Insights.Point> points, Map<String, String> basis) {
        return points.stream().map(p -> Map.<String, Object>of("text", p.text(), "basis",
                p.factIds().stream().map(basis::get).distinct().toList())).toList();
    }

    /** Líneas que se añaden al archivo publicado: la prosa y, rotulados, los puntos verificados. */
    private static List<String> publishedText(SummaryStore.Row row) {
        List<String> out = new ArrayList<>(row.paragraphs().stream().map(p -> (String) p.get("text")).toList());
        addPoints(out, "Hallazgo: ", row.insights().get("findings"));
        addPoints(out, "Conclusión: ", row.insights().get("conclusions"));
        addPoints(out, "Recomendación: ", row.insights().get("recommendations"));
        return out;
    }

    private static void addPoints(List<String> out, String prefix, Object points) {
        if (points instanceof List<?> list) {
            list.forEach(p -> out.add(prefix + ((Map<?, ?>) p).get("text")));
        }
    }

    private static Map<String, Object> view(SummaryStore.Row r, boolean stale, boolean cached) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("summary_id", r.id());
        m.put("report_id", r.reportId());
        m.put("content_hash", r.contentHash());
        m.put("status", r.status());
        m.put("paragraphs", r.paragraphs());
        m.put("unverified_count", r.unverifiedCount());
        m.put("model", r.model());
        m.put("prompt_version", r.promptVersion());
        m.put("generated_at", r.generatedAt());
        m.put("published_at", r.publishedAt());
        m.put("cached", cached);
        m.put("stale", stale);
        if (!r.insights().isEmpty()) {
            m.put("insights", r.insights());
        }
        return m;
    }
}
