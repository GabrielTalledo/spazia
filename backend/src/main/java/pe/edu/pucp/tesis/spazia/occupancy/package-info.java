/**
 * Conteos, agregados y nivel de ocupación.
 * Dependencias permitidas según modules.md §3 (D-02, RNF-22); CP-03 las comprueba en cada build.
 */
@ApplicationModule(allowedDependencies = {"shared", "shared :: web", "space", "devices"})
package pe.edu.pucp.tesis.spazia.occupancy;

import org.springframework.modulith.ApplicationModule;
