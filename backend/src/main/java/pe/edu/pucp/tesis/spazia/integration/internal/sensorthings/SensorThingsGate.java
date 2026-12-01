package pe.edu.pucp.tesis.spazia.integration.internal.sensorthings;

import io.micrometer.core.instrument.MeterRegistry;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.security.SecureRandom;
import java.util.HexFormat;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.MediaType;
import org.springframework.http.server.RequestPath;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;
import org.springframework.web.util.pattern.PathPattern;
import org.springframework.web.util.pattern.PathPatternParser;
import pe.edu.pucp.tesis.spazia.identity.FeatureSwitch;
import pe.edu.pucp.tesis.spazia.identity.FeatureSwitches;
import pe.edu.pucp.tesis.spazia.shared.web.Problem;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import tools.jackson.databind.json.JsonMapper;

/**
 * Puerta de la fachada SensorThings (SPEC-030 R13, R14; ADR-0026). Corre antes que la cadena de seguridad y que la clave: con el
 * interruptor {@code sensorthings_facade} apagado toda ruta {@code /sensorthings/**} o
 * {@code /api/sta/**} responde 404 con cualquier método, y encendido
 * todo método distinto de GET responde 405 con {@code Allow: GET}. Cuenta cada respuesta de la fachada en
 * {@code spazia_sensorthings_requests_total{status}} y marca {@code Cache-Control: no-store}.
 */
@Component
class SensorThingsGate extends OncePerRequestFilter {

    private static final PathPattern SENSORTHINGS = PathPatternParser.defaultInstance.parse("/sensorthings/**");
    private static final PathPattern STA = PathPatternParser.defaultInstance.parse("/api/sta/**");
    private static final SecureRandom RANDOM = new SecureRandom();

    private final FeatureSwitches switches;
    private final ProblemFactory problems;
    private final JsonMapper json;
    private final ObjectProvider<MeterRegistry> meters;

    SensorThingsGate(FeatureSwitches switches, ProblemFactory problems, JsonMapper json, ObjectProvider<MeterRegistry> meters) {
        this.switches = switches;
        this.problems = problems;
        this.json = json;
        this.meters = meters;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        var path = RequestPath.parse(request.getRequestURI(), request.getContextPath()).pathWithinApplication();
        return !SENSORTHINGS.matches(path) && !STA.matches(path);
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        try {
            res.setHeader("Cache-Control", "no-store");
            if (!switches.isEnabled(FeatureSwitch.SENSORTHINGS_FACADE)) {
                write(req, res, 404, "No encontramos lo que buscas");
                return;
            }
            if (!"GET".equals(req.getMethod())) {
                res.setHeader("Allow", "GET");
                write(req, res, 405, "Este servicio es solo de consulta");
                return;
            }
            chain.doFilter(req, res);
        } finally {
            MeterRegistry registry = meters.getIfAvailable();
            if (registry != null) {
                registry.counter("spazia_sensorthings_requests_total", "status", Integer.toString(res.getStatus())).increment();
            }
        }
    }

    /** Responde antes de la cadena de seguridad: fija aquí el identificador de correlación que esta aún no asignó. */
    private void write(HttpServletRequest req, HttpServletResponse res, int status, String title) throws IOException {
        if (req.getAttribute(ProblemFactory.CORRELATION_ATTRIBUTE) == null) {
            byte[] bytes = new byte[16];
            RANDOM.nextBytes(bytes);
            String id = HexFormat.of().formatHex(bytes);
            req.setAttribute(ProblemFactory.CORRELATION_ATTRIBUTE, id);
            res.setHeader("X-Correlation-Id", id);
        }
        Problem base = problems.build(req, status, null);
        Problem p = new Problem(base.type(), title, status, null, null, base.correlationId(), null);
        res.setStatus(status);
        res.setContentType(MediaType.APPLICATION_PROBLEM_JSON_VALUE);
        res.setCharacterEncoding("UTF-8");
        res.getOutputStream().write(json.writeValueAsBytes(p));
    }
}
