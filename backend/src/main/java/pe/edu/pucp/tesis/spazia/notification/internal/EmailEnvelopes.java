package pe.edu.pucp.tesis.spazia.notification.internal;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.notification.NotificationChannel;
import pe.edu.pucp.tesis.spazia.notification.internal.email.ClasspathEmailComposer;
import pe.edu.pucp.tesis.spazia.notification.internal.email.EmailKind;
import pe.edu.pucp.tesis.spazia.notification.internal.email.UnsubscribeTokens;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Convierte los avisos reclamados de una persona y un tipo en un mensaje: plantilla propia si es uno, resumen si son varios; cabeceras
 * de baja según el tipo y {@code Idempotency-Key} estable entre reintentos (SPEC-021 R13, R17, R18).
 */
@Component
class EmailEnvelopes {

    private final ClasspathEmailComposer composer;
    private final UnsubscribeTokens tokens;
    private final JsonMapper json;
    private final String origin;

    EmailEnvelopes(ClasspathEmailComposer composer, UnsubscribeTokens tokens, JsonMapper json,
                   @org.springframework.beans.factory.annotation.Value("${spazia.security.allowed-origin:http://localhost:5173}")
                   String origin) {
        this.composer = composer;
        this.tokens = tokens;
        this.json = json;
        this.origin = origin.replaceAll("/+$", "");
    }

    NotificationChannel.Envelope envelope(String to, UUID recipient, List<NotificationStore.Due> items, Instant now) {
        EmailKind kind = items.getFirst().kind();
        String key = sha256(String.join(",", items.stream().map(NotificationStore.Due::dedupKey).sorted().toList()));
        // El token sale del lote y no del reloj: un reintento con la misma Idempotency-Key repite el mensaje idéntico (R18).
        Instant issuedAt = items.stream().map(NotificationStore.Due::createdAt).min(Instant::compareTo).orElse(now);
        Optional<String> token = kind.unsubscribable() ? Optional.of(tokens.issueFor(recipient, kind, issuedAt, key)) : Optional.empty();
        if (items.size() == 1) {
            NotificationStore.Due item = items.getFirst();
            var mail = composer.compose(kind, templateFor(item.template(), kind), Locale.forLanguageTag("es-PE"), model(item.payload()),
                    token);
            return new NotificationChannel.Envelope(to, mail.subject(), mail.text(), mail.html(), mail.headers(), key);
        }
        Optional<String> unsubscribe = token.map(t -> origin + "/email/unsubscribe?token=" + t);
        EmailTemplate.Rendered digest = EmailTemplate.render(items.stream().map(NotificationStore.Due::payload).toList(),
                origin + "/notificaciones", origin + "/profile", unsubscribe);
        return new NotificationChannel.Envelope(to, digest.subject(), digest.text(), digest.html(),
                token.map(composer::headers).orElse(Map.of()), key);
    }

    private String templateFor(String code, EmailKind kind) {
        if (composer.has(code)) {
            return code;
        }
        return switch (kind) {
            case ALERT_CRITICAL -> "alert_critical";
            case ALERT -> "alert_raised";
            case RESERVATION -> "reservation_changed";
            case NOTICE -> "notice_published";
            case REPORT -> "report_ready";
            case DAILY_OPS -> "daily_ops";
            case REMINDER -> "reservation_reminder";
        };
    }

    /** Cargas anteriores solo traen título y cuerpo: el cuerpo pasa a ser el párrafo. */
    private Map<String, Object> model(String payload) {
        Map<String, Object> m = new LinkedHashMap<>();
        try {
            m.putAll(json.readValue(payload, new TypeReference<Map<String, Object>>() {
            }));
        } catch (RuntimeException e) {
            m.put("title", "Aviso nuevo");
        }
        if (!m.containsKey("rows") && !m.containsKey("paragraphs") && m.get("body") != null) {
            m.put("paragraphs", List.of(m.get("body")));
        }
        return m;
    }

    private static String sha256(String value) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(value.getBytes(StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 no disponible", e);
        }
    }
}
