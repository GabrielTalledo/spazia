package pe.edu.pucp.tesis.spazia.devices;

/** Motivos cerrados de rechazo de un mensaje del nodo (SPEC-006 R47); el código es el nombre en minúsculas. */
public enum RejectReason {
    SCHEMA_INVALID,
    UNKNOWN_NODE,
    UNASSIGNED_NODE,
    PARTITION_OUT_OF_RANGE,
    VARIABLE_NOT_ENABLED,
    VALUE_OUT_OF_RANGE,
    RATE_LIMITED,
    /** Conteo con una zona que no pertenece al espacio del nodo (DPR-119): se descarta ese conteo y se registra. */
    UNKNOWN_ZONE,
    /** Nodo dado de baja (SPEC-027 R2): sus mensajes se descartan y cuentan. */
    RETIRED;

    /** Valor que aparece en el registro y en la métrica {@code ingest_rejected_total{reason}}. */
    public String code() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }
}
