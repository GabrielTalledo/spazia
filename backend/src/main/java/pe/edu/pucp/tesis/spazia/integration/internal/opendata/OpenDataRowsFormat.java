package pe.edu.pucp.tesis.spazia.integration.internal.opendata;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import pe.edu.pucp.tesis.spazia.reporting.api.OpenData;

/**
 * Formatos de las filas de datos abiertos (public-api 1.2.0): JSON o CSV según {@code Accept}; cualquier otro, 406. En CSV las celdas
 * suprimidas van vacías y los textos se citan según RFC 4180.
 */
final class OpenDataRowsFormat {

    static final String CSV_HEADER = "period_start,space,variable,value,min,max,n,suppressed";
    private static final MediaType CSV = MediaType.parseMediaType("text/csv");

    private OpenDataRowsFormat() {
    }

    /** JSON si falta {@code Accept} o admite cualquier tipo; vacío si no admite JSON ni CSV o está mal formado. */
    static Optional<MediaType> negotiate(String accept) {
        if (accept == null || accept.isBlank()) {
            return Optional.of(MediaType.APPLICATION_JSON);
        }
        List<MediaType> wanted;
        try {
            wanted = MediaType.parseMediaTypes(accept);
        } catch (InvalidMediaTypeException e) {
            return Optional.empty();
        }
        List<MediaType> ranked = new ArrayList<>(wanted);
        ranked.sort(Comparator.comparingDouble(MediaType::getQualityValue).reversed());
        for (MediaType m : ranked) {
            if (m.getQualityValue() <= 0) {
                continue;
            }
            if (m.includes(MediaType.APPLICATION_JSON)) {
                return Optional.of(MediaType.APPLICATION_JSON);
            }
            if (m.includes(CSV)) {
                return Optional.of(CSV);
            }
        }
        return Optional.empty();
    }

    static Map<String, Object> json(OpenData.Row r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("period_start", r.periodStart().toString());
        m.put("space", r.space());
        m.put("variable", r.variable());
        m.put("value", r.value());
        m.put("min", r.min());
        m.put("max", r.max());
        m.put("n", r.n());
        m.put("suppressed", r.suppressed());
        return m;
    }

    static String csv(OpenData.RowPage page) {
        StringBuilder out = new StringBuilder(CSV_HEADER).append("\r\n");
        for (OpenData.Row r : page.items()) {
            out.append(r.periodStart()).append(',').append(quote(r.space())).append(',').append(quote(r.variable())).append(',')
                    .append(cell(r.value())).append(',').append(cell(r.min())).append(',').append(cell(r.max())).append(',')
                    .append(cell(r.n())).append(',').append(r.suppressed()).append("\r\n");
        }
        return out.toString();
    }

    private static String cell(Object v) {
        return v == null ? "" : v.toString();
    }

    private static String quote(String v) {
        if (v == null) {
            return "";
        }
        return v.contains(",") || v.contains("\"") || v.contains("\n") || v.contains("\r")
                ? "\"" + v.replace("\"", "\"\"") + "\"" : v;
    }
}
