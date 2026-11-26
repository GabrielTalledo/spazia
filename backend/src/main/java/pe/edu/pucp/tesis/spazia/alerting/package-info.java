/**
 * Reglas, evaluación y ciclo de vida de las alertas.
 * Dependencias permitidas según modules.md §3 (D-02, RNF-22); CP-03 las comprueba en cada build.
 */
@ApplicationModule(allowedDependencies = {"shared", "shared :: web", "space", "audit", "telemetry", "occupancy", "devices"})
package pe.edu.pucp.tesis.spazia.alerting;

import org.springframework.modulith.ApplicationModule;
