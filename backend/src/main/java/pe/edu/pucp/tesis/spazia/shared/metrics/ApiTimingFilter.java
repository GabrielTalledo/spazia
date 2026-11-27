package pe.edu.pucp.tesis.spazia.shared.metrics;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import java.io.IOException;
import java.time.Duration;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Mide cada petición de {@code /api/} (D-19) por fuera de la cadena de seguridad, para contar también los 401 y 403. Excluye el flujo
 * en vivo (dura minutos) y la salud sin sesión (la sonda la consulta cada minuto y sesgaría la latencia).
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE + 10)
class ApiTimingFilter extends OncePerRequestFilter {

    private final PlatformMetrics metrics;

    ApiTimingFilter(PlatformMetrics metrics) {
        this.metrics = metrics;
    }

    @Override
    protected boolean shouldNotFilter(HttpServletRequest request) {
        String path = request.getRequestURI();
        return !path.startsWith("/api/") || path.equals("/api/v1/stream") || path.equals("/api/v1/health");
    }

    @Override
    protected void doFilterInternal(HttpServletRequest req, HttpServletResponse res, FilterChain chain)
            throws ServletException, IOException {
        long start = System.nanoTime();
        int status = 500;
        try {
            chain.doFilter(req, res);
            status = res.getStatus();
        } finally {
            metrics.recordApi(Duration.ofNanos(System.nanoTime() - start), status);
        }
    }
}
