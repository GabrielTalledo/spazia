package pe.edu.pucp.tesis.spazia.occupancy.internal.quality;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.devices.ModelDeployments;
import pe.edu.pucp.tesis.spazia.occupancy.DriftSuspected;
import tools.jackson.databind.json.JsonMapper;

/**
 * Calidad diaria del conteo por zona y señal de deriva por nodo (FE-70, SPEC-024 R13, R14): a las 02:30 de Lima resume el día anterior
 * con la proporción de cada bandera, guarda la confianza media solo si existe (nulo = «sin dato») y, ante deriva, publica
 * {@link DriftSuspected} una sola vez por nodo y episodio. Idempotente: recalcular un día reemplaza su fila.
 */
@Component
class CountQualityJob {

    static final ZoneId LIMA = ZoneId.of("America/Lima");
    /** Muestras esperadas por zona y día con el periodo de publicación por defecto de 60 s. */
    static final int EXPECTED_PER_DAY = 1440;

    private static final Logger LOG = LoggerFactory.getLogger(CountQualityJob.class);

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final ModelDeployments deployments;
    private final ApplicationEventPublisher events;
    private final JsonMapper json;
    private final Clock clock;
    private final DriftDetector detector;

    CountQualityJob(JdbcClient jdbc, TransactionTemplate tx, ModelDeployments deployments, ApplicationEventPublisher events,
                    JsonMapper json, Clock clock,
                    @Value("${spazia.occupancy.drift.confidence-drop:0.10}") double confidenceDrop,
                    @Value("${spazia.occupancy.quality.ok-ratio-threshold:0.70}") double okRatioThreshold) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.deployments = deployments;
        this.events = events;
        this.json = json;
        this.clock = clock;
        this.detector = new DriftDetector(confidenceDrop, okRatioThreshold);
    }

    @Scheduled(cron = "0 30 2 * * *", zone = "America/Lima")
    void daily() {
        LocalDate yesterday = LocalDate.now(clock.withZone(LIMA)).minusDays(1);
        LOG.info("Calidad del conteo del {}: {} filas", yesterday, computeDay(yesterday));
    }

    /** Resume el día de Lima indicado y evalúa la deriva por nodo; devuelve las filas escritas. */
    int computeDay(LocalDate day) {
        Instant from = day.atStartOfDay(LIMA).toInstant();
        Instant to = day.plusDays(1).atStartOfDay(LIMA).toInstant();
        Integer rows = tx.execute(s -> {
            int n = jdbc.sql("""
                    INSERT INTO count_quality_day (space_id, zone_id, day, node_id, samples, expected_samples, ok, low_confidence,
                                                   degraded_light, skipped, fallback, error, mean_confidence)
                    SELECT space_id, zone_id, :day, (array_agg(node_id ORDER BY ts DESC))[1], count(*), :expected,
                           count(*) FILTER (WHERE quality = 'ok'), count(*) FILTER (WHERE quality = 'low_confidence'),
                           count(*) FILTER (WHERE quality = 'degraded_light'), count(*) FILTER (WHERE quality = 'skipped'),
                           count(*) FILTER (WHERE quality = 'fallback'), count(*) FILTER (WHERE quality = 'error'),
                           round(avg(confidence)::numeric, 3)
                    FROM occupancy_count WHERE ts >= :from AND ts < :to
                    GROUP BY space_id, zone_id
                    ON CONFLICT (space_id, zone_id, day) DO UPDATE SET node_id = EXCLUDED.node_id, samples = EXCLUDED.samples,
                        ok = EXCLUDED.ok, low_confidence = EXCLUDED.low_confidence, degraded_light = EXCLUDED.degraded_light,
                        skipped = EXCLUDED.skipped, fallback = EXCLUDED.fallback, error = EXCLUDED.error,
                        mean_confidence = EXCLUDED.mean_confidence
                    """).param("day", day).param("expected", EXPECTED_PER_DAY).param("from", from.atOffset(ZoneOffset.UTC))
                    .param("to", to.atOffset(ZoneOffset.UTC)).update();
            return n;
        });
        for (var node : jdbc.sql("SELECT DISTINCT node_id, space_id FROM count_quality_day WHERE day = ?").param(day)
                .query((rs, i) -> Map.entry(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class))).list()) {
            evaluateDrift(node.getKey(), node.getValue(), day);
        }
        return rows == null ? 0 : rows;
    }

    private void evaluateDrift(UUID nodeId, UUID spaceId, LocalDate day) {
        List<Double> recent = confidenceOf(nodeId, day.minusDays(6), day);
        Double baseline = deployments.activeModel(nodeId).map(m -> m.activatedAt().atZone(LIMA).toLocalDate())
                .map(start -> confidenceOf(nodeId, start.plusDays(1), start.plusDays(7))).filter(list -> list.stream().anyMatch(v -> v != null))
                .map(CountQualityJob::mean).orElse(null);
        Double okRatio = jdbc.sql("SELECT CASE WHEN sum(samples) > 0 THEN sum(ok)::float8 / sum(samples) END FROM count_quality_day "
                + "WHERE node_id = ? AND day = ?").param(nodeId).param(day).query(Double.class).single();
        Optional<DriftDetector.Finding> finding = detector.detect(recent, baseline, okRatio);
        if (finding.isEmpty()) {
            return;
        }
        boolean ongoing = jdbc.sql("SELECT count(*) > 0 FROM count_quality_day WHERE node_id = ? AND day = ? AND drift_suspected")
                .param(nodeId).param(day.minusDays(1)).query(Boolean.class).single();
        tx.executeWithoutResult(s -> {
            jdbc.sql("UPDATE count_quality_day SET drift_suspected = true WHERE node_id = ? AND day = ?").param(nodeId).param(day).update();
            if (!ongoing) {
                publish(nodeId, spaceId, finding.get());
            }
        });
    }

    private void publish(UUID nodeId, UUID spaceId, DriftDetector.Finding f) {
        Instant now = clock.instant();
        String payload = json.writeValueAsString(Map.of("metric", f.metric(), "baseline", f.baseline(), "current", f.current()));
        OffsetDateTime at = now.atOffset(ZoneOffset.UTC);
        jdbc.sql("""
                INSERT INTO node_event (node_event_id, node_id, msg_id, message_type, kind, payload, sent_at, received_at)
                VALUES (?, ?, ?, 'event', 'drift_suspected', ?::jsonb, ?, ?)
                """).param(UUID.randomUUID()).param(nodeId).param(UUID.randomUUID()).param(payload).param(at).param(at).update();
        events.publishEvent(new DriftSuspected(nodeId, spaceId, f.metric(), f.baseline(), f.current(), now));
    }

    private List<Double> confidenceOf(UUID nodeId, LocalDate from, LocalDate to) {
        List<Double> out = new ArrayList<>();
        out.addAll(jdbc.sql("SELECT avg(mean_confidence)::float8 FROM count_quality_day WHERE node_id = ? AND day BETWEEN ? AND ? GROUP BY day ORDER BY day")
                .param(nodeId).param(from).param(to).query(Double.class).list());
        return out;
    }

    private static Double mean(List<Double> values) {
        return Stream.of(values).flatMap(List::stream).filter(v -> v != null).mapToDouble(Double::doubleValue).average().orElse(Double.NaN);
    }
}
