package pe.edu.pucp.tesis.spazia.devices.internal.models;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Set;
import java.util.regex.Pattern;
import tools.jackson.databind.JsonNode;

/** Validación de los cuerpos de registro y de métricas contra el contrato (ModelVersion, AgentRelease, ModelMetrics). */
record ReleaseBody(String name, String version, String sha256, long sizeBytes, String minAgentVersion, String sourceWeightsSha256,
                   int inputSize, JsonNode metrics) {

    static final String AGENT_NAME = "spazia_node";
    /** Tamaño de entrada cuando no se declara: la columna es obligatoria y el contrato no lo exige. */
    private static final int DEFAULT_INPUT_SIZE = 640;
    private static final long MAX_SIZE = 104_857_600L;
    private static final Pattern NAME = Pattern.compile("^[a-z0-9_-]{1,40}$");
    private static final Pattern SEMVER = Pattern.compile("^\\d+\\.\\d+\\.\\d+(-[0-9A-Za-z.-]+)?$");
    private static final Pattern SHA256 = Pattern.compile("^[0-9a-f]{64}$");
    private static final Set<String> METRICS = Set.of("precision", "recall", "mae", "interval_coverage", "dataset_label",
            "evaluated_at", "notes");

    static ReleaseBody parse(ReleaseKind kind, JsonNode body) {
        boolean model = kind == ReleaseKind.MODEL;
        String name = model ? text(body, "name", NAME) : AGENT_NAME;
        long size = body.path("size_bytes").asLong(0);
        if (size < 1 || size > MAX_SIZE) {
            throw ModelError.invalid("size_bytes", "El tamaño debe estar entre 1 byte y 100 MiB.");
        }
        JsonNode metrics = model && body.hasNonNull("metrics") ? metrics(body.get("metrics")) : null;
        int inputSize = body.path("input_size").asInt(DEFAULT_INPUT_SIZE);
        if (inputSize < 32 || inputSize > 4096) {
            throw ModelError.invalid("input_size", "El tamaño de entrada no es válido.");
        }
        return new ReleaseBody(name, text(body, "version", SEMVER), text(body, "sha256", SHA256), size,
                text(body, "min_agent_version", SEMVER), model ? text(body, "source_weights_sha256", SHA256) : null, inputSize, metrics);
    }

    /** Métricas completas y sin campos extra (R4: sin ellas no hay aprobación). */
    static JsonNode metrics(JsonNode m) {
        if (m == null || !m.isObject() || !METRICS.containsAll(m.propertyNames())) {
            throw ModelError.invalid("metrics", "Las métricas tienen campos no admitidos.");
        }
        for (String ratio : new String[] {"precision", "recall", "interval_coverage"}) {
            number(m, ratio, 1);
        }
        number(m, "mae", Double.MAX_VALUE);
        String label = m.path("dataset_label").asString("");
        if (label.isEmpty() || label.length() > 120 || m.path("notes").asString("").length() > 500) {
            throw ModelError.invalid("dataset_label", "Revisa el nombre del conjunto de datos y las notas.");
        }
        try {
            LocalDate.parse(m.path("evaluated_at").asString(""));
        } catch (DateTimeParseException e) {
            throw ModelError.invalid("evaluated_at", "Usa una fecha AAAA-MM-DD.");
        }
        return m;
    }

    private static void number(JsonNode m, String field, double max) {
        JsonNode value = m.get(field);
        if (value == null || !value.isNumber() || value.asDouble() < 0 || value.asDouble() > max) {
            throw ModelError.invalid(field, "Falta la métrica o está fuera de rango.");
        }
    }

    private static String text(JsonNode body, String field, Pattern pattern) {
        String value = body.path(field).asString("");
        if (!pattern.matcher(value).matches()) {
            throw ModelError.invalid(field, "El valor falta o no es válido.");
        }
        return value;
    }
}
