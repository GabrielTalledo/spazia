package pe.edu.pucp.tesis.spazia.integration.internal;

import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.MediaType;
import org.springframework.http.server.PathContainer;
import org.springframework.http.server.RequestPath;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import pe.edu.pucp.tesis.spazia.identity.FeatureSwitch;
import pe.edu.pucp.tesis.spazia.identity.FeatureSwitches;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.Problem;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * Autenticación de {@code /api/public/**} por {@code X-Api-Key} (SPEC-022 R3 a R7, R9; CP-23). Orden: clave en la consulta (400, sin
 * autenticar), clave ausente, desconocida o revocada (401 idéntico), cuota por minuto compartida entre réplicas (429 con
 * {@code Retry-After}), alcance de la operación (403) y espacio fuera del alcance o inexistente (404 con el mismo cuerpo). Toda respuesta
 * autenticada lleva las cabeceras {@code RateLimit-*}. La clave nunca se registra. Decide sobre la ruta decodificada por segmentos,
 * la misma que usa Spring para enrutar, y deniega toda operación que el contrato no declara (INV-05). Los datos abiertos
 * ({@code /api/public/v1/open-data/**}, FE-90, ADR-0029, DPR-089) no piden clave: solo el límite por minuto por IP (429), configurable en
 * {@code spazia.open-data.quota-per-minute-per-ip} (60 por omisión). La fachada {@code /sensorthings/**} (SPEC-030 R14) pasa por la
 * misma clave, cuota, alcances y cabeceras,
 * igual que su variante {@code /api/sta/**}; el interruptor y el 405 los resuelve antes {@code SensorThingsGate}.
 */
@Component
class ApiKeyAuthenticationFilter extends OncePerRequestFilter {

    private static final Set<String> KEY_PARAMS = Set.of("api_key", "key", "apikey", "token");
    private static final PathPattern PUBLIC = PathPatternParser.defaultInstance.parse("/api/public/**");
    private static final PathPattern SPACE = PathPatternParser.defaultInstance.parse("/api/public/v1/spaces/{space_id}/**");
    private static final PathPattern SENSORTHINGS = PathPatternParser.defaultInstance.parse("/sensorthings/**");
    private static final PathPattern STA = PathPatternParser.defaultInstance.parse("/api/sta/**");
    private static final PathPattern OPEN_DATA = PathPatternParser.defaultInstance.parse("/api/public/v1/open-data/**");
    static final String VIEWER_HEADER = "CloudFront-Viewer-Address";

    private final ApiClientStore clients;
    private final PublicScopes scopes;
    private final WindowLimiter limiter;
    private final FeatureSwitches switches;
    private final ProblemFactory problems;
    private final JsonMapper json;
    private final ObjectProvider<MeterRegistry> meters;
    private final Clock clock;
    private final boolean trustViewerAddress;
    private final int openDataPerMinute;

    ApiKeyAuthenticationFilter(ApiClientStore clients, PublicScopes scopes, WindowLimiter limiter, FeatureSwitches switches,
                               ProblemFactory problems, JsonMapper json, ObjectProvider<MeterRegistry> meters, Clock clock,
                               @Value("${spazia.security.origin-secret-enabled:false}") boolean trustViewerAddress,
                               @Value("${spazia.open-data.quota-per-minute-per-ip:60}") int openDataPerMinute) {
        if (openDataPerMinute <= 0) {
            throw new IllegalArgumentException("spazia.open-data.quota-per-minute-per-ip debe ser mayor que cero");
        }
        this.openDataPerMinute = openDataPerMinute;
        this.trustViewerAddress = trustViewerAddress;
        this.clients = clients;
        this.scopes = scopes;
        this.limiter = limiter;
        this.switches = switches;
        this.problems = problems;
        this.json = json;
        this.meters = meters;
        this.clock = clock;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        PathContainer path = routed(request);
        return !PUBLIC.matches(path) && !facade(path);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        try {
            authenticate(req, res, chain);
        } finally {
            MeterRegistry registry = meters.getIfAvailable();
            // La fachada cuenta en su propia métrica (SensorThingsGate), que envuelve también sus respuestas 404 y 405.
            if (registry != null && !facade(routed(req))) {
                registry.counter("spazia_public_api_requests_total", "status", Integer.toString(res.getStatus())).increment();
            }
        }
    }

    private void authenticate(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        res.setHeader("Cache-Control", "no-store");
        if (!switches.isEnabled(FeatureSwitch.PUBLIC_API)) {
            write(req, res, 503, "La API pública no está disponible por ahora", null, null);
            return;
        }
        if (OPEN_DATA.matches(routed(req))) {
            openData(req, res, chain);
            return;
        }
        List<String> names = queryNames(req.getQueryString());
        Optional<String> leaked = names.stream().filter(n -> KEY_PARAMS.contains(n.toLowerCase(Locale.ROOT))).findFirst();
        if (leaked.isPresent()) {
            write(req, res, 400, "La clave de acceso solo se acepta en la cabecera X-Api-Key", "api_key_in_query",
                    List.of(new FieldIssue(leaked.get(), "Envía la clave en la cabecera X-Api-Key, nunca en la dirección.")));
            return;
        }
        Optional<PublicClient> found = clients.authenticate(req.getHeader("X-Api-Key"));
        if (found.isEmpty()) {
            write(req, res, 401, "La clave de acceso falta o no es válida", null, null);
            return;
        }
        PublicClient client = found.get();
        PathContainer path = routed(req);
        var scoped = SPACE.matchAndExtract(path);
        UUID space = scoped == null ? null : uuid(scoped.getUriVariables().get("space_id"));
        UUID usageSpace = space != null && client.covers(space) ? space : client.spaceIds().getFirst();
        WindowLimiter.Window w = limiter.hit("api_client", client.apiClientId().toString(), client.quotaPerMinute(),
                Duration.ofMinutes(1), clock.instant());
        clients.recordUse(client.apiClientId(), usageSpace, !w.allowed(), clock.instant());
        res.setHeader("RateLimit-Limit", Integer.toString(w.limit()));
        res.setHeader("RateLimit-Remaining", Integer.toString(w.remaining()));
        res.setHeader("RateLimit-Reset", Long.toString(w.resetSeconds()));
        if (!w.allowed()) {
            res.setHeader("Retry-After", Long.toString(w.resetSeconds()));
            write(req, res, 429, "Superaste la cuota de consultas; intenta en un minuto", null, null);
            return;
        }
        Optional<PublicScopes.Operation> op = scopes.match(req.getMethod(), path);
        if (op.isPresent() && !client.scopes().containsAll(op.get().scopes())) {
            write(req, res, 403, "Tu clave no tiene acceso a este recurso", null, null);
            return;
        }
        if (op.isEmpty() || (scoped != null && (space == null || !client.covers(space) || !clients.spaceActive(space)))) {
            write(req, res, 404, "No encontramos lo que buscas", null, null);
            return;
        }
        List<FieldIssue> unknown = names.stream().filter(n -> !op.get().queryParams().contains(n))
                .map(n -> new FieldIssue(n, "Este parámetro no es válido para esta consulta.")).toList();
        if (!unknown.isEmpty()) {
            write(req, res, 400, facade(path) ? "Esta consulta no está disponible en la fachada"
                    : "Los parámetros de la consulta no son válidos", null, unknown);
            return;
        }
        req.setAttribute(PublicClient.ATTRIBUTE, client);
        chain.doFilter(req, res);
    }

    /** Datos abiertos: sin clave ni cliente; ventana fija compartida por IP del visitante (ADR-0029). */
    private void openData(HttpServletRequest req, HttpServletResponse res, FilterChain chain) throws ServletException, IOException {
        WindowLimiter.Window w = limiter.hit("ip", "open-data|" + viewer(req), openDataPerMinute, Duration.ofMinutes(1),
                clock.instant());
        if (!w.allowed()) {
            res.setHeader("Retry-After", Long.toString(w.resetSeconds()));
            write(req, res, 429, "Hiciste muchas consultas seguidas; intenta en un minuto", null, null);
            return;
        }
        chain.doFilter(req, res);
    }

    /**
     * IP del visitante. Detrás de CloudFront {@code getRemoteAddr} es el borde y todos compartirían la cuota; la cabecera del borde
     * ({@code ip:puerto}) solo se usa si se confía en el origen, porque sin esa confianza cualquiera la escribiría para eludir el límite.
     */
    private String viewer(HttpServletRequest req) {
        String header = trustViewerAddress ? req.getHeader(VIEWER_HEADER) : null;
        if (header == null || header.isBlank() || header.length() > 64) {
            return String.valueOf(req.getRemoteAddr());
        }
        int colon = header.lastIndexOf(':');
        return (colon > 0 ? header.substring(0, colon) : header).replace("[", "").replace("]", "").strip();
    }

    private static boolean facade(PathContainer path) {
        return SENSORTHINGS.matches(path) || STA.matches(path);
    }

    /** Ruta tal como la ve el enrutador de Spring: segmentos decodificados y sin parámetros de matriz al comparar. */
    private static PathContainer routed(HttpServletRequest request) {
        return RequestPath.parse(request.getRequestURI(), request.getContextPath()).pathWithinApplication();
    }

    /** {@code space_id} de la ruta, o nulo si no es un UUID (que luego responde 404). */
    private static UUID uuid(String raw) {
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static List<String> queryNames(String query) {
        List<String> out = new ArrayList<>();
        if (query == null) {
            return out;
        }
        for (String pair : query.split("&")) {
            if (!pair.isEmpty()) {
                String raw = pair.split("=", 2)[0];
                try {
                    out.add(URLDecoder.decode(raw, StandardCharsets.UTF_8));
                } catch (IllegalArgumentException e) {
                    out.add(raw);
                }
            }
        }
        return out;
    }

    private void write(HttpServletRequest req, HttpServletResponse res, int status, String title, String code,
                       List<FieldIssue> errors) throws IOException {
        Problem base = problems.build(req, status, code, errors);
        Problem p = new Problem(base.type(), title, status, null, code, base.correlationId(), base.errors());
        res.setStatus(status);
        res.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        res.setCharacterEncoding("UTF-8");
        res.getOutputStream().write(json.writeValueAsBytes(p));
    }
}
