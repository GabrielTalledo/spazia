/**
 * Lecturas por minuto, agregados y estado vigente por espacio.
 * Dependencias permitidas según modules.md §3 (D-02, RNF-22); CP-03 las comprueba en cada build.
 */
@ApplicationModule(allowedDependencies = {"shared", "shared :: web", "space", "devices"})
package pe.edu.pucp.tesis.spazia.telemetry;

import org.springframework.modulith.ApplicationModule;
