package pe.edu.pucp.tesis.spazia.reporting.internal.quality;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.TreeSet;
import java.util.UUID;
import java.util.function.Predicate;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.IndicatorSources;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.Stats;
import pe.edu.pucp.tesis.spazia.space.SpaceDirectory;
import pe.edu.pucp.tesis.spazia.space.SpaceProfile;

/**
 * Calidad del dato por nodo en 6 h, 24 h o 7 días (FE-47, RNF-05): completitud contra lo esperado (un minuto por minuto en horario
 * de apertura y uno cada 5 min fuera, D-05), edad del dato, huecos y latencia por salto. La latencia del borde y la de escritura no
 * tienen fuente medida todavía y salen nulas (TODO(SPEC-015): registrar marcas por salto), nunca estimadas (INV-03).
 */
@Service
public class QualityService {

    public enum Window {
        H6("6h", Duration.ofHours(6)), H24("24h", Duration.ofHours(24)), D7("7d", Duration.ofDays(7));

        final String wire;
        final Duration span;

        Window(String wire, Duration span) {
            this.wire = wire;
            this.span = span;
        }

        public static Optional<Window> of(String text) {
            for (Window w : values()) {
                if (w.wire.equals(text)) {
                    return Optional.of(w);
                }
            }
            return Optional.empty();
        }

        public String wire() {
            return wire;
        }
    }

    public record Gap(Instant from, Instant to) {
    }

    public record NodeQuality(UUID nodeId, String nodeName, UUID spaceId, Window window, Instant from, Instant to, double completeness,
                              Double ageP50s, Double ageP95s, int gapCount, List<Gap> gaps, Double edgeMs, Double ingestMs, Double storeMs) {
    }

    static final int MAX_GAPS = 100;
    static final long IDLE_BUCKET_MIN = 5;

    private final JdbcClient jdbc;
    private final SpaceDirectory spaces;
    private final Clock clock;

    QualityService(JdbcClient jdbc, SpaceDirectory spaces, Clock clock) {
        this.jdbc = jdbc;
        this.spaces = spaces;
        this.clock = clock;
    }

    /** Nodos asignados al espacio en algún momento de la ventana. */
    public List<UUID> nodesOf(UUID space, Window w) {
        Instant to = clock.instant().truncatedTo(ChronoUnit.MINUTES);
        return jdbc.sql("SELECT DISTINCT node_id FROM node_assignment WHERE space_id = ? AND valid && tstzrange(?, ?) ORDER BY node_id")
                .param(space).param(IndicatorSources.utc(to.minus(w.span))).param(IndicatorSources.utc(to)).query(UUID.class).list();
    }

    public Optional<NodeQuality> node(UUID nodeId, Window w) {
        Instant to = clock.instant().truncatedTo(ChronoUnit.MINUTES);
        Instant from = to.minus(w.span);
        Optional<String> name = jdbc.sql("SELECT COALESCE(display_name, 'Nodo sin nombre') FROM node WHERE node_id = ?").param(nodeId)
                .query(String.class).optional();
        if (name.isEmpty()) {
            return Optional.empty();
        }
        UUID space = jdbc.sql("SELECT space_id FROM node_assignment WHERE node_id = ? AND valid @> ?::timestamptz ORDER BY lower(valid) DESC LIMIT 1")
                .param(nodeId).param(IndicatorSources.utc(to.minusSeconds(1))).query(UUID.class).optional().orElse(null);
        Predicate<Instant> open = openPredicate(space);
        TreeSet<Instant> data = dataMinutes(nodeId, from, to);
        List<Double> ages = jdbc.sql("""
                        SELECT EXTRACT(EPOCH FROM ingested_at - ts) FROM reading_minute
                        WHERE node_id = ? AND ts >= ? AND ts < ? AND n > 0 AND NOT ts_skewed
                        """).param(nodeId).param(IndicatorSources.utc(from)).param(IndicatorSources.utc(to))
                .query((rs, i) -> Math.max(0, rs.getDouble(1))).list();
        List<Double> ingest = jdbc.sql("""
                        SELECT EXTRACT(EPOCH FROM received_at - sent_at) * 1000 FROM node_event
                        WHERE node_id = ? AND received_at >= ? AND received_at < ? AND NOT ts_skewed AND sent_at IS NOT NULL
                        """).param(nodeId).param(IndicatorSources.utc(from)).param(IndicatorSources.utc(to))
                .query((rs, i) -> Math.max(0, rs.getDouble(1))).list();
        List<Gap> gaps = gaps(data, from, to, open);
        List<Gap> longest = gaps.stream().sorted(Comparator.comparing((Gap g) -> Duration.between(g.from(), g.to())).reversed())
                .limit(MAX_GAPS).sorted(Comparator.comparing(Gap::from)).toList();
        return Optional.of(new NodeQuality(nodeId, name.get(), space, w, from, to, completeness(data, from, to, open),
                Stats.percentile(ages, 0.5), Stats.percentile(ages, 0.95), gaps.size(), longest, null, Stats.percentile(ingest, 0.95), null));
    }

    private Predicate<Instant> openPredicate(UUID space) {
        if (space == null) {
            return t -> true;
        }
        Optional<SpaceProfile> profile = spaces.profile(space);
        return profile.<Predicate<Instant>>map(p -> t -> p.openingHours().isOpen(t, p.timezone())).orElse(t -> true);
    }

    private TreeSet<Instant> dataMinutes(UUID nodeId, Instant from, Instant to) {
        TreeSet<Instant> out = new TreeSet<>();
        jdbc.sql("""
                        SELECT DISTINCT ts FROM reading_minute WHERE node_id = ? AND ts >= ? AND ts < ? AND n > 0
                        UNION SELECT DISTINCT date_trunc('minute', ts) FROM occupancy_count WHERE node_id = ? AND ts >= ? AND ts < ?
                        """)
                .param(nodeId).param(IndicatorSources.utc(from)).param(IndicatorSources.utc(to))
                .param(nodeId).param(IndicatorSources.utc(from)).param(IndicatorSources.utc(to))
                .query((rs, i) -> out.add(IndicatorSources.instant(rs, 1))).list();
        return out;
    }

    /** Muestras recibidas entre esperadas: cada minuto abierto espera una; fuera de horario, cada tramo de 5 min espera una. */
    static double completeness(TreeSet<Instant> data, Instant from, Instant to, Predicate<Instant> open) {
        long expected = 0;
        long received = 0;
        for (Instant t = from; t.isBefore(to); t = t.plus(1, ChronoUnit.MINUTES)) {
            if (open.test(t)) {
                expected++;
                received += data.contains(t) ? 1 : 0;
            } else if (Duration.between(from, t).toMinutes() % IDLE_BUCKET_MIN == 0) {
                expected++;
                Instant end = t.plus(IDLE_BUCKET_MIN, ChronoUnit.MINUTES);
                Instant next = data.ceiling(t);
                received += next != null && next.isBefore(end) ? 1 : 0;
            }
        }
        return expected == 0 ? 0 : Math.min(1, (double) received / expected);
    }

    /** Huecos: saltos entre minutos con dato (y con los bordes de la ventana) mayores que dos periodos de publicación. */
    static List<Gap> gaps(TreeSet<Instant> data, Instant from, Instant to, Predicate<Instant> open) {
        List<Gap> out = new ArrayList<>();
        Instant prev = from;
        boolean first = true;
        for (Instant t : data) {
            long tolerance = (open.test(prev) ? 2 : 2 * IDLE_BUCKET_MIN) * 60;
            long jump = Duration.between(prev, t).getSeconds();
            if (first ? jump >= tolerance : jump > tolerance) {
                out.add(new Gap(first ? prev : prev.plus(1, ChronoUnit.MINUTES), t));
            }
            prev = t;
            first = false;
        }
        long tolerance = (open.test(prev) ? 2 : 2 * IDLE_BUCKET_MIN) * 60;
        if (Duration.between(prev, to).getSeconds() > tolerance) {
            out.add(new Gap(first ? from : prev.plus(1, ChronoUnit.MINUTES), to));
        }
        return out;
    }
}
