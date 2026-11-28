package pe.edu.pucp.tesis.spazia.devices.internal.models;

import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.TreeMap;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Esquema de parámetros del agente en su forma canónica (claves ordenadas, sin espacios, UTF-8) y su huella (ADR-0024). Produce los
 * mismos bytes que el nodo, que declara esa huella en su Shadow.
 */
record AgentParamsSchema(String canonical, String sha256) {

    private static final int MAX_BYTES = 8192;
    private static final JsonMapper JSON = JsonMapper.shared();

    static AgentParamsSchema of(JsonNode schema) {
        if (!schema.isObject()) {
            throw invalid("El esquema de parámetros debe ser un objeto JSON.");
        }
        StringBuilder out = new StringBuilder();
        write(out, schema);
        byte[] bytes = out.toString().getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_BYTES) {
            throw invalid("El esquema de parámetros supera los 8 KB.");
        }
        try {
            return new AgentParamsSchema(out.toString(), HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }

    static ModelError invalid(String message) {
        return new ModelError(422, "params_schema", message);
    }

    private static void write(StringBuilder out, JsonNode node) {
        if (node.isObject()) {
            TreeMap<String, JsonNode> sorted = new TreeMap<>();
            node.propertyNames().forEach(name -> sorted.put(name, node.get(name)));
            out.append('{');
            sorted.forEach((name, value) -> {
                if (out.charAt(out.length() - 1) != '{') {
                    out.append(',');
                }
                out.append(JSON.writeValueAsString(name)).append(':');
                write(out, value);
            });
            out.append('}');
        } else if (node.isArray()) {
            out.append('[');
            for (int i = 0; i < node.size(); i++) {
                if (i > 0) {
                    out.append(',');
                }
                write(out, node.get(i));
            }
            out.append(']');
        } else if (node.isString()) {
            out.append(JSON.writeValueAsString(node.asString()));
        } else if (node.isIntegralNumber()) {
            out.append(node.bigIntegerValue());
        } else if (node.isNumber()) {
            String plain = BigDecimal.valueOf(node.asDouble()).toPlainString();
            out.append(plain.indexOf('.') < 0 ? plain + ".0" : plain);
        } else {
            out.append(node.isNull() ? "null" : String.valueOf(node.asBoolean()));
        }
    }
}
