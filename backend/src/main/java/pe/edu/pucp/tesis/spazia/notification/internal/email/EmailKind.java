package pe.edu.pucp.tesis.spazia.notification.internal.email;

import java.util.Arrays;
import java.util.Optional;

/** Tipos de correo configurables por persona (SPEC-021 R11-R13, DPR-032); el código coincide con {@code notification.email_kind}. */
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

    /** La alerta de severidad alta no se puede desactivar. */
    public boolean configurable() {
        return this != ALERT_CRITICAL;
    }

    /** Solo los opcionales llevan baja en un clic; reserva y alerta crítica son transaccionales o de seguridad (DPR-032). */
    public boolean unsubscribable() {
        return this != ALERT_CRITICAL && this != RESERVATION;
    }

    public static Optional<EmailKind> fromCode(String code) {
        return Arrays.stream(values()).filter(k -> k.code.equals(code)).findFirst();
    }
}
