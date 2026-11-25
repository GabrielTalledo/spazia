package pe.edu.pucp.tesis.spazia.devices;

/** Motivos cerrados de rechazo de un mensaje del nodo (SPEC-006 R47); el código es el nombre en minúsculas. */
public enum RejectReason {
    SCHEMA_INVALID,
    UNKNOWN_NODE,
    UNASSIGNED_NODE,
    PARTITION_OUT_OF_RANGE,
    VARIABLE_NOT_ENABLED,
    VALUE_OUT_OF_RANGE,
    RATE_LIMITED;

    /** Valor que aparece en el registro y en la métrica {@code ingest_rejected_total{reason}}. */
    public String code() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }
}
