/**
 * Recomendaciones de horario y condiciones.
 * Dependencias permitidas según modules.md §3 (D-02, RNF-22); CP-03 las comprueba en cada build.
 */
@ApplicationModule(allowedDependencies = {"shared", "shared :: web", "space", "telemetry", "occupancy", "booking"})
package pe.edu.pucp.tesis.spazia.recommendation;

import org.springframework.modulith.ApplicationModule;
