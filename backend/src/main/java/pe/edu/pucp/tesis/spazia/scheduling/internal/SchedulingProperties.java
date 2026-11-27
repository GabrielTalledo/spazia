package pe.edu.pucp.tesis.spazia.scheduling.internal;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * Parámetros del motor del planificador (D-16, AP-14, SD-09). Los valores por defecto son los del diseño: lote de 10 cada 30 s por
 * réplica, 3 reintentos con espera exponencial desde 60 s y una ejecución interrumpida se da por fallida a los 15 min [SUPUESTO].
 *
 * @param pollEnabled si la réplica reclama tareas (las pruebas lo apagan y llaman al motor directamente)
 * @param pollIntervalMs intervalo entre reclamos
 * @param batchSize ejecuciones reclamadas por vuelta
 * @param retryBaseSeconds espera del primer reintento; se duplica en cada intento
 * @param staleMinutes antigüedad a partir de la cual una ejecución en curso se considera interrumpida
 * @param minPeriodMinutes separación mínima entre dos ventanas de una expresión periódica [SUPUESTO]
 */
@ConfigurationProperties("spazia.scheduling")
record SchedulingProperties(
        @DefaultValue("true") boolean pollEnabled,
        @DefaultValue("30000") long pollIntervalMs,
        @DefaultValue("10") int batchSize,
        @DefaultValue("60") long retryBaseSeconds,
        @DefaultValue("15") long staleMinutes,
        @DefaultValue("5") long minPeriodMinutes) {
}
