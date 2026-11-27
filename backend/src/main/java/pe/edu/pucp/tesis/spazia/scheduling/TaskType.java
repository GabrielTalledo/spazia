package pe.edu.pucp.tesis.spazia.scheduling;

import java.util.Arrays;

/**
 * Catálogo de tipos de tarea programada (SD-09, D-16). Cada tipo tiene exactamente un manejador, registrado por el módulo dueño
 * mediante {@link ScheduledTaskHandler}. El código coincide con {@code scheduled_task.kind} y con el enum del contrato.
 *
 * <p>Dueños: REPORT, BULLETIN, RECALC y DAILY_OPS_REPORT en {@code reporting}; NOTICE en {@code notification}; COMMAND (incluye el
 * mensaje de pantalla programado) y CERT_EXPIRY en {@code devices}; MAINTENANCE_PLAN, PURGE, DUMP y PARTITION_MAINTENANCE en
 * {@code operations}. Los tipos de plataforma solo existen con alcance global (DLT-017).
 */
public enum TaskType {
  REPORT("report", false),
  BULLETIN("bulletin", false),
  NOTICE("notice", false),
  COMMAND("command", false),
  MAINTENANCE_PLAN("maintenance_plan", false),
  PURGE("purge", true),
  DUMP("dump", true),
  RECALC("recalc", false),
  CERT_EXPIRY("cert_expiry", true),
  PARTITION_MAINTENANCE("partition_maintenance", true),
  DAILY_OPS_REPORT("daily_ops_report", true);

  private final String code;
  private final boolean globalOnly;

  TaskType(String code, boolean globalOnly) {
    this.code = code;
    this.globalOnly = globalOnly;
  }

  /** Código persistido y expuesto en la API. */
  public String code() {
    return code;
  }

  /** Verdadero si el tipo solo admite alcance global (ck_scheduled_task_global_kind). */
  public boolean globalOnly() {
    return globalOnly;
  }

  /** Tipo a partir de su código; lanza {@link IllegalArgumentException} si no existe. */
  public static TaskType fromCode(String code) {
    return Arrays.stream(values())
        .filter(t -> t.code.equals(code))
        .findFirst()
        .orElseThrow(() -> new IllegalArgumentException("Tipo de tarea desconocido: " + code));
  }
}
