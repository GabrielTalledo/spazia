package pe.edu.pucp.tesis.spazia.reporting.internal.daily;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Clock;
import java.time.Duration;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.reporting.DailyOpsReports;
import pe.edu.pucp.tesis.spazia.reporting.DailyOpsReportsReady;
import pe.edu.pucp.tesis.spazia.reporting.Fact;
import pe.edu.pucp.tesis.spazia.reporting.Narration;
import pe.edu.pucp.tesis.spazia.reporting.NarrationRequest;
import pe.edu.pucp.tesis.spazia.reporting.ReportNarrator;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Genera y lee el parte diario de operación (SPEC-021 R15 y R16, RF-28). La narración es opcional: sin proveedor, sin presupuesto o con una
 * cifra sin verificar, el parte sale solo con hechos. Se reutiliza la narración mientras no cambien los hechos del espacio y la fecha.
 */
@Component
class DailyOpsService implements DailyOpsReports {

    private static final Logger LOG = LoggerFactory.getLogger(DailyOpsService.class);

    private record Narrative(String status, List<String> paragraphs, String model, String promptVersion) {
    }

    private final JdbcClient jdbc;
    private final DailyOpsFacts facts;
    private final ObjectProvider<ReportNarrator> narrator;
    private final ApplicationEventPublisher events;
    private final TransactionTemplate tx;
    private final JsonMapper json;
    private final Clock clock;
    private final Duration retention;

    DailyOpsService(JdbcClient jdbc, DailyOpsFacts facts, ObjectProvider<ReportNarrator> narrator, ApplicationEventPublisher events,
                    TransactionTemplate tx, JsonMapper json, Clock clock,
                    @Value("${spazia.reporting.daily.retention-days:90}") int retentionDays) {
        this.jdbc = jdbc;
        this.facts = facts;
        this.narrator = narrator;
        this.events = events;
        this.tx = tx;
        this.json = json;
        this.clock = clock;
        this.retention = Duration.ofDays(retentionDays);
    }

    /**
     * Un parte por espacio activo y fecha; repetir la ejecución actualiza las mismas filas. La falla de un espacio no detiene a los demás:
     * se anuncian los partes listos y la ejecución termina con error para que la tarea la reintente.
     */
    void generate(LocalDate date) {
        List<UUID> ids = new ArrayList<>();
        int failed = 0;
        for (UUID space : jdbc.sql("SELECT space_id FROM space WHERE status = 'active' ORDER BY name").query(UUID.class).list()) {
            try {
                ids.add(generate(space, date));
            } catch (RuntimeException e) {
                failed++;
                // Solo el tipo del error: su mensaje puede arrastrar valores de la consulta.
                LOG.warn("daily_ops.space_failed space_id={} report_date={} error={}", space, date, e.getClass().getSimpleName());
            }
        }
        if (!ids.isEmpty()) {
            UUID run = UUID.nameUUIDFromBytes(("daily_ops:" + date).getBytes(StandardCharsets.UTF_8));
            tx.executeWithoutResult(s -> events.publishEvent(new DailyOpsReportsReady(run, date, ids, clock.instant())));
        }
        if (failed > 0) {
            throw new IllegalStateException("No se generó el parte diario de " + failed + " espacio(s).");
        }
    }

    private UUID generate(UUID space, LocalDate date) {
        List<DailyOpsFacts.Section> sections = facts.sections(space, date, clock.instant());
        String body = json.writeValueAsString(sections);
        String hash = sha256(body);
        Narrative narrative = cached(space, date, hash).orElseGet(() -> narrate(space, date, hash, sections));
        boolean partial = sections.stream().flatMap(s -> s.facts().stream()).anyMatch(i -> i.value() == null && i.text() == null);
        String paragraphs = narrative.paragraphs().isEmpty() ? null
                : json.writeValueAsString(narrative.paragraphs().stream().map(p -> Map.of("text", p)).toList());
        return jdbc.sql("""
                        INSERT INTO daily_ops_report (daily_ops_report_id, space_id, report_date, status, sections, content_hash,
                                                      narrative, narrative_status, model, prompt_version, generated_at)
                        VALUES (?, ?, ?, ?, CAST(? AS jsonb), ?, CAST(? AS jsonb), ?, ?, ?, ?)
                        ON CONFLICT (space_id, report_date) DO UPDATE SET status = EXCLUDED.status, sections = EXCLUDED.sections,
                            content_hash = EXCLUDED.content_hash, narrative = EXCLUDED.narrative,
                            narrative_status = EXCLUDED.narrative_status, model = EXCLUDED.model,
                            prompt_version = EXCLUDED.prompt_version, generated_at = EXCLUDED.generated_at
                        RETURNING daily_ops_report_id
                        """)
                .params(UUID.randomUUID(), space, date, partial ? "partial" : "ready", body, hash, paragraphs, narrative.status(),
                        narrative.model(), narrative.promptVersion(), clock.instant().atOffset(ZoneOffset.UTC))
                .query(UUID.class).single();
    }

    private Optional<Narrative> cached(UUID space, LocalDate date, String hash) {
        return jdbc.sql("SELECT narrative::text, model, prompt_version FROM daily_ops_report WHERE space_id = ? AND report_date = ? "
                        + "AND content_hash = ? AND narrative_status = 'ok'")
                .params(space, date, hash)
                .query((rs, i) -> new Narrative("ok", texts(rs.getString(1)), rs.getString(2), rs.getString(3))).optional();
    }

    private Narrative narrate(UUID space, LocalDate date, String hash, List<DailyOpsFacts.Section> sections) {
        ReportNarrator port = narrator.getIfAvailable();
        if (port == null) {
            return new Narrative("ai_disabled", List.of(), null, null);
        }
        List<Fact> list = new ArrayList<>();
        for (DailyOpsFacts.Section s : sections) {
            for (DailyOpsFacts.Item i : s.facts()) {
                if (i.value() != null || i.text() != null) {
                    list.add(new Fact(s.section() + "." + list.size(), s.label() + ": " + i.label(), i.value(), i.unit(), i.text()));
                }
            }
        }
        Narration n = port.narrate(new NarrationRequest(NarrationRequest.NarrationKind.DAILY_OPS, space, null, hash, list,
                date.minusDays(1), date, false));
        if (n.status() != Narration.Status.OK) {
            return new Narrative(n.status().name().toLowerCase(Locale.ROOT), List.of(), null, null);
        }
        List<String> kept = n.paragraphs().stream().filter(DailyOpsService::verified).limit(4).map(Narration.Paragraph::text).toList();
        if (kept.isEmpty()) {
            return new Narrative("omitted", List.of(), n.model(), n.promptVersion());
        }
        return new Narrative("ok", kept, n.model(), n.promptVersion());
    }

    /** Un párrafo se conserva solo si todas sus cifras se verificaron contra los hechos (R15, INV-09). */
    private static boolean verified(Narration.Paragraph p) {
        return p.figures() == null || p.figures().stream().allMatch(f -> f.verified() && f.factId() != null);
    }

    @Override
    public List<DailyOpsView> byIds(List<UUID> ids) {
        if (ids.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                        SELECT d.daily_ops_report_id, d.space_id, s.name, d.report_date, d.sections::text, d.narrative::text
                          FROM daily_ops_report d JOIN space s ON s.space_id = d.space_id
                         WHERE d.daily_ops_report_id IN (:ids) ORDER BY s.name
                        """)
                .param("ids", ids)
                .query((rs, i) -> new DailyOpsView(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                        rs.getObject(4, LocalDate.class), lines(rs.getString(5)), texts(rs.getString(6))))
                .list();
    }

    List<DailyOpsFacts.Section> sections(String body) {
        return json.readValue(body, new TypeReference<List<DailyOpsFacts.Section>>() { });
    }

    private List<Section> lines(String body) {
        return sections(body).stream().map(s -> new Section(s.section(), s.label(),
                s.facts().stream().map(i -> new FactLine(i.label(), formatted(i))).toList())).toList();
    }

    private static String formatted(DailyOpsFacts.Item i) {
        if (i.text() != null) {
            return i.text();
        }
        if (i.value() == null) {
            return "Sin datos";
        }
        String number = i.value().toPlainString();
        return i.unit() == null ? number : number + " " + i.unit();
    }

    private List<String> texts(String narrative) {
        if (narrative == null) {
            return List.of();
        }
        List<Map<String, String>> list = json.readValue(narrative, new TypeReference<List<Map<String, String>>>() { });
        return list.stream().map(m -> m.get("text")).toList();
    }

    Map<String, Object> narrativeView(String narrative) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("narrative", narrative == null ? null : texts(narrative).stream().map(t -> Map.of("text", t)).toList());
        return m;
    }

    @Scheduled(cron = "${spazia.reporting.daily.purge-cron:0 20 3 * * *}", zone = "America/Lima")
    void purge() {
        jdbc.sql("DELETE FROM daily_ops_report WHERE report_date < ?")
                .params(LocalDate.ofInstant(clock.instant().minus(retention), ZoneOffset.UTC)).update();
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
