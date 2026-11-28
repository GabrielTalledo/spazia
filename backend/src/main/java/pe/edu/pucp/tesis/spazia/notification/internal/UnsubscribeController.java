package pe.edu.pucp.tesis.spazia.notification.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.notification.internal.email.UnsubscribeTokens;
import pe.edu.pucp.tesis.spazia.shared.AuditRequested;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import org.springframework.context.ApplicationEventPublisher;

/**
 * Baja en un clic RFC 8058 (SPEC-021 R14, DLT-045): el token firmado es la única credencial. {@code POST} desactiva el tipo y responde
 * 204 aunque ya estuviera aplicado o la cuenta no exista; {@code GET} solo describe. El token nunca se registra.
 */
@RestController
class UnsubscribeController {

    private static final int PER_MINUTE = 10;

    private record Window(long minute, int count) {
    }

    private final UnsubscribeTokens tokens;
    private final EmailPreferences preferences;
    private final ProblemFactory problems;
    private final ApplicationEventPublisher events;
    private final Clock clock;
    private final boolean trustViewerAddress;
    /** Límite por réplica: la ruta solo cambia una preferencia con un token firmado, así que no necesita estado compartido. */
    private final Map<String, Window> windows = new ConcurrentHashMap<>();

    UnsubscribeController(UnsubscribeTokens tokens, EmailPreferences preferences, ProblemFactory problems,
                          ApplicationEventPublisher events, Clock clock,
                          @Value("${spazia.notification.email.unsubscribe.trust-viewer-address:false}") boolean trustViewerAddress,
                          @Value("${spazia.security.origin-secret-enabled:false}") boolean originSecretEnabled) {
        this.tokens = tokens;
        this.preferences = preferences;
        this.problems = problems;
        this.events = events;
        this.clock = clock;
        // La cabecera del visitante solo vale si toda petición ya probó venir de CloudFront (X-Origin-Verify); si no, cualquiera la forja.
        this.trustViewerAddress = trustViewerAddress && originSecretEnabled;
    }

    @GetMapping("/api/v1/email-unsubscribe")
    ResponseEntity<?> describe(@RequestParam(name = "token", required = false) String token, HttpServletRequest request) {
        return with(token, request, v -> ResponseEntity.ok(Map.of("kind", v.kind().code(), "already_applied", preferences.tokenUsed(v.tokenHash()))));
    }

    @PostMapping("/api/v1/email-unsubscribe")
    @Transactional
    ResponseEntity<?> apply(@RequestParam(name = "token", required = false) String token,
                            @RequestParam(name = "List-Unsubscribe", required = false) String action, HttpServletRequest request) {
        return with(token, request, v -> {
            if (!"One-Click".equals(action)) {
                return problems.response(request, 400, "malformed_body", List.of());
            }
            Instant now = clock.instant();
            if (preferences.accountExists(v.userId())
                    && preferences.recordUse(v.tokenHash(), v.userId(), v.kind(), v.kid(), now)) {
                preferences.set(v.userId(), v.kind(), false, "one_click", now);
                events.publishEvent(new AuditRequested("notification.email_unsubscribed", "app_user", v.userId(), null, v.userId(),
                        Map.of("kind", v.kind().code())));
            }
            return ResponseEntity.status(HttpStatus.NO_CONTENT).build();
        });
    }

    private ResponseEntity<?> with(String token, HttpServletRequest request,
                                   java.util.function.Function<UnsubscribeTokens.Verified, ResponseEntity<?>> action) {
        Instant now = clock.instant();
        if (limited(ViewerAddress.of(request, trustViewerAddress), now)) {
            long retryAfter = 60 - now.getEpochSecond() % 60;
            var problem = problems.response(request, 429, "rate_limited", List.of());
            return ResponseEntity.status(429).headers(problem.getHeaders()).header(HttpHeaders.RETRY_AFTER, String.valueOf(retryAfter))
                    .body(problem.getBody());
        }
        try {
            UnsubscribeTokens.Verified v = tokens.verify(token, now);
            return v.kind().unsubscribable() ? action.apply(v)
                    : problems.response(request, 403, "kind_not_unsubscribable", List.of());
        } catch (UnsubscribeTokens.MalformedToken e) {
            return problems.response(request, 400, "malformed_token", List.of());
        } catch (UnsubscribeTokens.InvalidToken e) {
            return problems.response(request, 401, e.code(), List.of());
        } catch (UnsubscribeTokens.UnknownKey e) {
            return problems.response(request, 404, "unknown_key", List.of());
        }
    }

    private boolean limited(String address, Instant now) {
        long minute = now.getEpochSecond() / 60;
        if (windows.size() > 10_000) {
            windows.values().removeIf(w -> w.minute() != minute);
        }
        return windows.merge(String.valueOf(address), new Window(minute, 1),
                (old, one) -> old.minute() == minute ? new Window(minute, old.count() + 1) : one).count() > PER_MINUTE;
    }
}
