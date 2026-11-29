/**
 * Política de reservas, calendario, reservas, cierres y eventos.
 * Dependencias permitidas según modules.md §3 (D-02, RNF-22); CP-03 las comprueba en cada build.
 * F5 (DPR-079): scheduling para las tareas de lista de espera, inasistencia y series; occupancy::query para el registro de asistencia.
 */
@ApplicationModule(allowedDependencies = {"shared", "shared :: web", "space", "audit", "scheduling", "occupancy", "occupancy :: query"})
package pe.edu.pucp.tesis.spazia.booking;

import org.springframework.modulith.ApplicationModule;
