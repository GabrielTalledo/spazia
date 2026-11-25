package pe.edu.pucp.tesis.spazia.shared;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

/** {@code ETag} de las lecturas de respaldo (D-08 L988–L997, R22): resumen del contenido y comparación con {@code If-None-Match}. */
public final class ETags {

    private ETags() {
    }

    /** ETag fuerte entre comillas a partir de las partes que definen el contenido (SHA-256 truncado a 16 bytes). */
    public static String of(String... parts) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            for (String part : parts) {
                digest.update(part.getBytes(StandardCharsets.UTF_8));
                digest.update((byte) 0);
            }
            return "\"" + HexFormat.of().formatHex(digest.digest(), 0, 16) + "\"";
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Si {@code If-None-Match} (lista, {@code *} o validadores débiles) incluye el ETag actual. */
    public static boolean matches(String ifNoneMatch, String etag) {
        if (ifNoneMatch == null) {
            return false;
        }
        for (String candidate : ifNoneMatch.split(",")) {
            String c = candidate.trim();
            if (c.equals("*") || (c.startsWith("W/") ? c.substring(2) : c).equals(etag)) {
                return true;
            }
        }
        return false;
    }

    /** 200 con cuerpo y {@code ETag}, o 304 sin cuerpo si el cliente ya tiene esa versión; siempre se revalida (R22). */
    public static ResponseEntity<String> respond(String body, String etag, String ifNoneMatch) {
        ResponseEntity.BodyBuilder out = ResponseEntity.status(matches(ifNoneMatch, etag) ? 304 : 200)
                .header(HttpHeaders.ETAG, etag).cacheControl(CacheControl.noCache().cachePrivate());
        return matches(ifNoneMatch, etag) ? out.build() : out.contentType(MediaType.APPLICATION_JSON).body(body);
    }
}
