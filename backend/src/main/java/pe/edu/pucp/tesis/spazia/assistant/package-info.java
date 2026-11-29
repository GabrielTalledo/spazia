/**
 * Conversaciones, herramientas y cuotas del asistente.
 * Dependencias permitidas según modules.md §3 (D-02, RNF-22); CP-03 las comprueba en cada build.
 */
@ApplicationModule(allowedDependencies = {"shared", "shared :: web", "space", "audit", "telemetry", "occupancy", "occupancy :: query", "booking", "booking :: query", "alerting", "alerting :: query", "reporting", "reporting :: query", "reporting :: api", "devices", "devices :: query", "devices :: api", "recommendation", "recommendation :: query", "identity", "identity :: query", "scheduling"})
package pe.edu.pucp.tesis.spazia.assistant;

import org.springframework.modulith.ApplicationModule;
