package pe.edu.pucp.tesis.spazia.notification.internal.telegram;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.notification.api.TelegramChannel;
import pe.edu.pucp.tesis.spazia.notification.internal.ApiSupport;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.AuditRequested;

/**
 * Vínculo propio del operador con Telegram (FE-37, SPEC-026 R13 y R16): nunca expone el identificador del chat; el código se muestra
 * una sola vez y se emiten como máximo 5 por hora.
 */
@RestController
class TelegramLinkController {

    private static final String BASE = "/api/v1/me/telegram-link";
    private static final int CODES_PER_HOUR = 5;

    private final ApiSupport api;
    private final TelegramChannel channel;
    private final TelegramBotApi bot;
    private final TelegramLinkStore store;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    TelegramLinkController(ApiSupport api, TelegramChannel channel, TelegramBotApi bot, TelegramLinkStore store,
                           ApplicationEventPublisher events, Clock clock) {
        this.api = api;
        this.channel = channel;
        this.bot = bot;
        this.store = store;
        this.events = events;
        this.clock = clock;
    }

    @GetMapping(BASE)
    ResponseEntity<?> status(HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = api.requireRole("operator", request);
        if (denied.isPresent()) {
            return denied.get();
        }
        Optional<Instant> linked = store.linkedAt(me());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("linked", linked.isPresent());
        body.put("linked_at", linked.map(Instant::toString).orElse(null));
        body.put("channel_enabled", channel.available());
        return ResponseEntity.ok(body);
    }

    @DeleteMapping(BASE)
    ResponseEntity<?> unlink(HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = api.requireRole("operator", request);
        if (denied.isPresent()) {
            return denied.get();
        }
        UUID me = me();
        if (!store.unlink(me)) {
            return api.problem(request, 404, null);
        }
        events.publishEvent(new AuditRequested("telegram.unlinked", "telegram_link", me, null, me, Map.of()));
        return ResponseEntity.noContent().build();
    }

    @PostMapping(BASE + "/code")
    ResponseEntity<?> code(HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = api.requireRole("operator", request);
        if (denied.isPresent()) {
            return denied.get();
        }
        Optional<String> username = channel.available() ? bot.username() : Optional.empty();
        if (username.isEmpty()) {
            return api.problem(request, 409, "telegram_unavailable");
        }
        UUID me = me();
        Instant now = clock.instant();
        if (store.codesSince(me, now.minus(Duration.ofHours(1))) >= CODES_PER_HOUR) {
            ResponseEntity<?> limited = api.problem(request, 429, null);
            return ResponseEntity.status(429).headers(limited.getHeaders()).header("Retry-After", "3600").body(limited.getBody());
        }
        TelegramChannel.LinkCode issued = channel.issueLinkCode(me);
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("deep_link", "https://t.me/" + username.get() + "?start=" + issued.code());
        body.put("code", issued.code());
        body.put("expires_at", now.plusSeconds(issued.expiresInSeconds()).toString());
        return ResponseEntity.status(201).body(body);
    }

    private static UUID me() {
        return ApiSupport.actor().map(Actor::userId).orElseThrow();
    }
}
