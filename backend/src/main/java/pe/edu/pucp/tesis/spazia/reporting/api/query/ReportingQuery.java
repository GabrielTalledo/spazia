package pe.edu.pucp.tesis.spazia.reporting.api.query;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.IndicatorCatalog;
import pe.edu.pucp.tesis.spazia.reporting.internal.indicators.IndicatorService;
import pe.edu.pucp.tesis.spazia.reporting.internal.quality.QualityService;

/** Indicadores y calidad de datos para el asistente (T-12, T-14, T-15), sobre los mismos servicios que los reportes. */
@Component
public class ReportingQuery {

    private final IndicatorService indicators;
    private final QualityService quality;
    private final Clock clock;

    ReportingQuery(IndicatorService indicators, QualityService quality, Clock clock) {
        this.indicators = indicators;
        this.quality = quality;
        this.clock = clock;
    }

    /** Nombre legible y unidad de un indicador del catálogo, para rotular su gráfico (T-12, T-14; SPEC-020 §2.1). */
    public record IndicatorLabel(String name, String unit) {
    }

    public Optional<IndicatorLabel> indicatorLabel(String code) {
        return IndicatorCatalog.find(code).map(d -> new IndicatorLabel(d.name(), d.unit()));
    }

    public List<Map<String, Object>> indicator(UUID spaceId, String code, Instant from, Instant to) {
        return indicators.daily(spaceId, from, to, List.of(code)).stream().map(d -> {
            Map<String, Object> m = new LinkedHashMap<>();
            m.put("indicator_code", d.code());
            m.put("day", d.day().toString());
            m.put("value", d.value());
            m.put("completeness", d.completeness());
            return m;
        }).toList();
    }

    /** Calidad de la ventana estándar que cubre desde {@code from}; valores nulos sin nodos asignados. */
    public Map<String, Object> dataQuality(UUID spaceId, Instant from) {
        QualityService.Window[] windows = QualityService.Window.values();
        boolean lastDay = Duration.between(from, clock.instant()).compareTo(Duration.ofHours(24)) <= 0;
        QualityService.Window window = lastDay ? windows[0] : windows[windows.length - 1];
        var measured = quality.nodesOf(spaceId, window).stream().findFirst().flatMap(node -> quality.node(node, window));
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("window", window.wire());
        out.put("from", measured.map(q -> q.from().toString()).orElse(null));
        out.put("to", measured.map(q -> q.to().toString()).orElse(null));
        out.put("completeness", measured.map(QualityService.NodeQuality::completeness).orElse(null));
        out.put("age_p95_s", measured.map(QualityService.NodeQuality::ageP95s).orElse(null));
        return out;
    }
}
