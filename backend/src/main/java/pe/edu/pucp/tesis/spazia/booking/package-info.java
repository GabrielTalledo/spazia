/**
 * Política de reservas, calendario, reservas, cierres y eventos.
 * Dependencias permitidas según modules.md §3 (D-02, RNF-22); CP-03 las comprueba en cada build.
 */
@ApplicationModule(allowedDependencies = {"shared", "shared :: web", "space", "audit"})
package pe.edu.pucp.tesis.spazia.booking;

import org.springframework.modulith.ApplicationModule;
