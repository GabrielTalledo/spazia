package pe.edu.pucp.tesis.spazia.scheduling;

import java.time.Instant;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;

/**
 * Interfaz de proveedor del planificador (SPI, modules.md §2). Cada módulo dueño de un {@link TaskType} publica un bean que la
 * implementa; el motor de {@code scheduling} reclama la ejecución de la ventana ({@code FOR UPDATE SKIP LOCKED}, una por ventana) y
 * llama a {@link #run(TaskContext)}. Una excepción marca la ejecución como fallida y programa el reintento (3 con espera
 * exponencial, D-16); el manejador debe ser idempotente por {@code taskRunId}, porque un reintento repite la misma ventana.
 */
public interface ScheduledTaskHandler {

  /** Tipo que atiende; el motor rechaza dos manejadores para el mismo tipo al arrancar. */
  TaskType type();

  /**
   * Valida los parámetros al guardar la tarea (SR-01); los problemas se devuelven como 400. Por defecto no exige nada.
   *
   * @param spaceId espacio de la tarea, nulo si es global
   */
  default List<FieldIssue> validate(UUID spaceId, Map<String, Object> params) {
    return List.of();
  }

  /** Ejecuta la tarea de una ventana. */
  void run(TaskContext context) throws Exception;

  /**
   * Datos de la ejecución.
   *
   * @param scheduledTaskId tarea programada
   * @param taskRunId ejecución de la ventana (clave de idempotencia)
   * @param spaceId espacio, vacío si el alcance es global
   * @param scheduledFor inicio de la ventana
   * @param attempt intento, de 1 a 4
   * @param timezone zona de la tarea (por defecto America/Lima)
   * @param params parámetros validados de la tarea
   */
  record TaskContext(
      UUID scheduledTaskId,
      UUID taskRunId,
      Optional<UUID> spaceId,
      Instant scheduledFor,
      int attempt,
      ZoneId timezone,
      Map<String, Object> params) {

    public TaskContext {
      params = Map.copyOf(params);
    }
  }
}
