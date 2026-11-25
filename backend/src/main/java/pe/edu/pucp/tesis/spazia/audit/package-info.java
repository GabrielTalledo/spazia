/**
 * Registro de auditoría solo inserción y su consulta.
 * Dependencias permitidas según modules.md §3 (D-02, RNF-22); CP-03 las comprueba en cada build.
 */
@ApplicationModule(allowedDependencies = {"shared"})
package pe.edu.pucp.tesis.spazia.audit;

import org.springframework.modulith.ApplicationModule;
