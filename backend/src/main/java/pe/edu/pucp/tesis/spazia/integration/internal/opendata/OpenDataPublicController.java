package pe.edu.pucp.tesis.spazia.integration.internal.opendata;

import jakarta.servlet.http.HttpServletRequest;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.reporting.api.OpenData;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.Problem;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;

/**
 * Datos abiertos de la API pública 1.2.0 (FE-90, ADR-0029, SPEC-030 R17 y R18): sin clave, con caché pública de 1 h, solo agregados
 * de 1 h o más que {@code reporting} ya suprimió. El límite por IP lo aplica el filtro de la API pública antes de llegar aquí.
 */
@RestController
@RequestMapping("/api/public/v1/open-data/datasets")
class OpenDataPublicController {

    static final String CACHE = "public, max-age=3600";
    private static final Pattern SLUG = Pattern.compile("^[a-z0-9-]{3,60}$");
    private static final MediaType CSV = MediaType.parseMediaType("text/csv");

    private final OpenData openData;
    private final ProblemFactory problems;

    OpenDataPublicController(OpenData openData, ProblemFactory problems) {
        this.openData = openData;
        this.problems = problems;
    }

    @GetMapping
    ResponseEntity<?> list() {
        return cached().body(openData.publishedCards().stream().map(OpenDataPublicController::card).toList());
    }

    @GetMapping("/{slug}")
    ResponseEntity<?> one(@PathVariable("slug") String slug, HttpServletRequest req) {
        Optional<OpenData.DatasetCard> card = SLUG.matcher(slug).matches() ? openData.card(slug) : Optional.empty();
        return card.<ResponseEntity<?>>map(c -> cached().body(card(c))).orElseGet(() -> problems.response(req, 404, List.of()));
    }

    @GetMapping("/{slug}/rows")
    ResponseEntity<?> rows(@PathVariable("slug") String slug, @RequestParam(name = "from", required = false) String from,
                           @RequestParam(name = "to", required = false) String to,
                           @RequestParam(name = "cursor", required = false) String cursor,
                           @RequestParam(name = "limit", required = false) String limit, HttpServletRequest req) {
        Optional<MediaType> format = OpenDataRowsFormat.negotiate(req.getHeader(HttpHeaders.ACCEPT));
        if (format.isEmpty()) {
            Problem base = problems.build(req, 406, List.of());
            return ResponseEntity.status(406).contentType(MediaType.APPLICATION_PROBLEM_JSON).body(new Problem(base.type(),
                    "Solo entregamos este conjunto en JSON o CSV", 406, null, null, base.correlationId(), null));
        }
        if (!SLUG.matcher(slug).matches()) {
            return problems.response(req, 404, List.of());
        }
        Query q;
        try {
            q = Query.of(from, to, cursor, limit);
        } catch (Query.Invalid e) {
            return problems.response(req, 400, List.of(new FieldIssue(e.field, e.getMessage())));
        }
        Optional<OpenData.RowPage> page;
        try {
            page = openData.rows(slug, q.from(), q.to(), q.cursor(), q.limit());
        } catch (IllegalArgumentException e) {
            return problems.response(req, 400, List.of(new FieldIssue(q.cursor() == null ? "to" : "cursor",
                    "El rango o el cursor no son válidos: el rango no puede superar 366 días.")));
        }
        if (page.isEmpty()) {
            return problems.response(req, 404, List.of());
        }
        ResponseEntity.BodyBuilder ok = cached();
        String next = page.get().nextCursor();
        if (next != null) {
            ok.header(HttpHeaders.LINK, "<" + req.getRequestURI() + "?from=" + q.from() + "&to=" + q.to() + "&limit=" + q.limit()
                    + "&cursor=" + URLEncoder.encode(next, StandardCharsets.UTF_8) + ">; rel=\"next\"");
        }
        if (CSV.equals(format.get())) {
            return ok.contentType(new MediaType("text", "csv", StandardCharsets.UTF_8)).body(OpenDataRowsFormat.csv(page.get()));
        }
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("slug", slug);
        body.put("items", page.get().items().stream().map(OpenDataRowsFormat::json).toList());
        body.put("next_cursor", next);
        return ok.contentType(MediaType.APPLICATION_JSON).body(body);
    }

    private static ResponseEntity.BodyBuilder cached() {
        return ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, CACHE);
    }

    private static Map<String, Object> card(OpenData.DatasetCard c) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("slug", c.slug());
        m.put("title", c.title());
        m.put("description", c.description());
        m.put("kind", c.kind());
        m.put("granularity", c.granularity());
        m.put("variables", c.variables());
        m.put("spaces", c.spaces().stream().map(s -> {
            Map<String, Object> space = new LinkedHashMap<>();
            space.put("name", s.name());
            space.put("district", s.district());
            return space;
        }).toList());
        m.put("license", c.license());
        m.put("k_min", c.kMin());
        m.put("from", c.from().toString());
        m.put("to", c.to() == null ? null : c.to().toString());
        m.put("updated_at", c.updatedAt().toString());
        return m;
    }

    /** Parámetros de la consulta de filas, ya validados. */
    record Query(LocalDate from, LocalDate to, String cursor, int limit) {

        static final class Invalid extends RuntimeException {
            final String field;

            Invalid(String field, String message) {
                super(message);
                this.field = field;
            }
        }

        static Query of(String from, String to, String cursor, String limit) {
            LocalDate first = date("from", from);
            LocalDate last = date("to", to);
            if (cursor != null && (cursor.isBlank() || cursor.length() > 200)) {
                throw new Invalid("cursor", "El cursor no es válido.");
            }
            int size = 1000;
            if (limit != null) {
                try {
                    size = Integer.parseInt(limit);
                } catch (NumberFormatException e) {
                    size = 0;
                }
                if (size < 1 || size > 5000) {
                    throw new Invalid("limit", "Indica un límite entre 1 y 5000.");
                }
            }
            return new Query(first, last, cursor, size);
        }

        private static LocalDate date(String field, String raw) {
            if (raw == null || raw.isBlank()) {
                throw new Invalid(field, "Indica la fecha en formato AAAA-MM-DD.");
            }
            try {
                return LocalDate.parse(raw);
            } catch (DateTimeParseException e) {
                throw new Invalid(field, "Indica la fecha en formato AAAA-MM-DD.");
            }
        }
    }
}
