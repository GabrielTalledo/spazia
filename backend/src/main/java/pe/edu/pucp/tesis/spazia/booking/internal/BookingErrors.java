package pe.edu.pucp.tesis.spazia.booking.internal;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Convierte cada {@link BookingException} de las rutas de reservas en su Problem RFC 9457 con {@code code} (SPEC-025 §2.1); el
 * exceso de ritmo (DLT-028) añade {@code Retry-After}.
 */
@RestControllerAdvice(basePackages = "pe.edu.pucp.tesis.spazia.booking.internal")
@Order(Ordered.HIGHEST_PRECEDENCE)
class BookingErrors {

    private final BookingAccess access;

    BookingErrors(BookingAccess access) {
        this.access = access;
    }

    @ExceptionHandler(BookingException.class)
    ResponseEntity<?> rejected(HttpServletRequest request, BookingException e) {
        ResponseEntity<?> problem = access.problem(request, e);
        if (e instanceof BookingRateLimit.RateLimited limited) {
            return ResponseEntity.status(problem.getStatusCode()).headers(problem.getHeaders())
                    .header("Retry-After", Long.toString(limited.retryAfterSeconds())).body(problem.getBody());
        }
        return problem;
    }
}
