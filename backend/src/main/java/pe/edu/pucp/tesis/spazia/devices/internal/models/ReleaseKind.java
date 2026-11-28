package pe.edu.pucp.tesis.spazia.devices.internal.models;

/** Los dos artefactos firmados que comparten ciclo (SPEC-023 R1 a R4 y R18): modelo y versión del agente. */
enum ReleaseKind {

    MODEL("model_version", "model_version_id", "model_version", "ncnn"),
    AGENT("agent_release", "agent_release_id", "agent_release", "agent_bundle");

    final String table;
    final String idColumn;
    final String entity;
    final String format;

    ReleaseKind(String table, String idColumn, String entity, String format) {
        this.table = table;
        this.idColumn = idColumn;
        this.entity = entity;
        this.format = format;
    }

    /** Valor de {@code kind} en el manifiesto firmado. */
    String manifestKind() {
        return this == MODEL ? "model" : "agent";
    }
}
