package pe.edu.pucp.tesis.spazia.shared;

import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Lectura de las condiciones vigentes de un espacio para el evento {@code state} del flujo en vivo (03 D-08, SPEC-006 §2).
 * {@code telemetry} la implementa con su consulta de {@code /current}; mientras no exista, el flujo envía solo la clave y la versión
 * y el cliente consulta {@code /current}. Devuelve el cuerpo de {@code CurrentConditions} como mapa de claves en inglés.
 */
public interface LiveStateSource {

    Optional<Map<String, Object>> current(UUID spaceId);
}
