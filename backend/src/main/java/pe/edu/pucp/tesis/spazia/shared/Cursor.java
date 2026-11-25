package pe.edu.pucp.tesis.spazia.shared;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Base64;
import java.util.UUID;

/**
 * Cursor opaco de listas por {@code (ts, id)} (OC-02): el desempate por identificador evita saltos y repeticiones cuando varias filas
 * comparten instante. Se codifica en base64 URL sin relleno; un texto ajeno se rechaza con {@link IllegalArgumentException}.
 */
public record Cursor(Instant ts, UUID id) {

    public String encode() {
        String raw = ts.toString() + "|" + id;
        return Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
    }

    public static Cursor decode(String text) {
        try {
            String raw = new String(Base64.getUrlDecoder().decode(text), StandardCharsets.UTF_8);
            int bar = raw.indexOf('|');
            return new Cursor(Instant.parse(raw.substring(0, bar)), UUID.fromString(raw.substring(bar + 1)));
        } catch (RuntimeException e) {
            throw new IllegalArgumentException("Cursor inválido", e);
        }
    }
}
