package pe.edu.pucp.tesis.spazia.notification.internal.email;

/** Tipos de correo configurables por persona (SPEC-021 R11); el código coincide con {@code notification.email_kind}. */
public enum EmailKind {
    ALERT_CRITICAL("alert_critical", 1),
    ALERT("alert", 2),
    RESERVATION("reservation", 3),
    NOTICE("notice", 4),
    REPORT("report", 5),
    DAILY_OPS("daily_ops", 6),
    REMINDER("reminder", 7);

    private final String code;
    private final int priority;

    EmailKind(String code, int priority) {
        this.code = code;
        this.priority = priority;
    }

    public String code() {
        return code;
    }

    /** Prioridad de salida cuando se agota el presupuesto diario: 1 es la más alta. */
    public int priority() {
        return priority;
    }
}
