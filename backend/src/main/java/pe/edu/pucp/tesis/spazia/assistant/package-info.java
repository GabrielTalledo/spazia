/**
 * Conversaciones, herramientas y cuotas del asistente.
 * Dependencias permitidas según modules.md §3 (D-02, RNF-22); CP-03 las comprueba en cada build.
 */
@ApplicationModule(allowedDependencies = {"shared", "space", "audit", "telemetry", "occupancy", "booking", "alerting", "reporting", "devices", "recommendation", "identity", "scheduling"})
package pe.edu.pucp.tesis.spazia.assistant;

import org.springframework.modulith.ApplicationModule;
