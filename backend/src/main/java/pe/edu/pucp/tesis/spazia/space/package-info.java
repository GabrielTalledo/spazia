/**
 * Espacios, zonas, variables habilitadas y fotos.
 * Dependencias permitidas según modules.md §3 (D-02, RNF-22); CP-03 las comprueba en cada build.
 * «shared :: web» es la interfaz de errores RFC 9457 del mismo módulo shared (FE-82).
 */
@ApplicationModule(allowedDependencies = {"shared", "shared :: web"})
package pe.edu.pucp.tesis.spazia.space;

import org.springframework.modulith.ApplicationModule;
