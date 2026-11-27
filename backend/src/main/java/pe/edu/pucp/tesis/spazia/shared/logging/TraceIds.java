package pe.edu.pucp.tesis.spazia.shared.logging;

import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Identificadores de correlación (AP-17, DLT-020): el trace-id de {@code traceparent} (W3C) y el {@code correlation_id} de la petición
 * son el mismo valor de 32 hex; en la base se guarda como uuid para unir nodo, cola y núcleo con una sola búsqueda.
 */
public final class TraceIds {

    private static final Pattern TRACEPARENT = Pattern.compile("^[0-9a-f]{2}-([0-9a-f]{32})-[0-9a-f]{16}-[0-9a-f]{2}$");
    private static final Pattern HEX32 = Pattern.compile("^[0-9a-fA-F]{32}$");

    private TraceIds() {
    }

    /** uuid de un {@code traceparent} válido, o vacío. */
    public static UUID fromTraceparent(String traceparent) {
        if (traceparent == null) {
            return null;
        }
        Matcher m = TRACEPARENT.matcher(traceparent.trim());
        return m.matches() ? fromHex(m.group(1)) : null;
    }

    /** uuid desde 32 hex, un uuid con guiones o un {@code traceparent}; {@code null} si el texto no es ninguno (el trace-id nulo no cuenta). */
    public static UUID parse(String text) {
        if (text == null || text.isBlank()) {
            return null;
        }
        String t = text.trim();
        try {
            UUID id = HEX32.matcher(t).matches() ? fromHex(t) : t.length() == 36 ? UUID.fromString(t) : fromTraceparent(t);
            return id == null || (id.getMostSignificantBits() == 0 && id.getLeastSignificantBits() == 0) ? null : id;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private static UUID fromHex(String hex) {
        return UUID.fromString(hex.substring(0, 8) + "-" + hex.substring(8, 12) + "-" + hex.substring(12, 16) + "-"
                + hex.substring(16, 20) + "-" + hex.substring(20));
    }
}
