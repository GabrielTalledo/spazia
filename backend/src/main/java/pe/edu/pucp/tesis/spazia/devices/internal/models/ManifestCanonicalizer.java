package pe.edu.pucp.tesis.spazia.devices.internal.models;

import java.nio.charset.StandardCharsets;
import java.util.Map;
import java.util.TreeMap;

/**
 * Serialización canónica JCS (RFC 8785) del manifiesto (ADR-0022): objeto plano de textos y enteros, claves en orden UTF-16, UTF-8 sin
 * salto final. Son los bytes que se firman.
 */
final class ManifestCanonicalizer {

    private ManifestCanonicalizer() {
    }

    static byte[] canonical(Map<String, Object> manifest) {
        StringBuilder out = new StringBuilder("{");
        new TreeMap<>(manifest).forEach((key, value) -> {
            if (out.length() > 1) {
                out.append(',');
            }
            quote(out, key);
            out.append(':');
            if (value instanceof String text) {
                quote(out, text);
            } else if (value instanceof Integer || value instanceof Long) {
                out.append(value);
            } else {
                throw new IllegalArgumentException("El manifiesto solo admite textos y enteros: " + key);
            }
        });
        return out.append('}').toString().getBytes(StandardCharsets.UTF_8);
    }

    private static void quote(StringBuilder out, String text) {
        out.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\b' -> out.append("\\b");
                case '\t' -> out.append("\\t");
                case '\n' -> out.append("\\n");
                case '\f' -> out.append("\\f");
                case '\r' -> out.append("\\r");
                default -> {
                    if (c < 0x20) {
                        out.append(String.format("\\u%04x", (int) c));
                    } else {
                        out.append(c);
                    }
                }
            }
        }
        out.append('"');
    }
}
