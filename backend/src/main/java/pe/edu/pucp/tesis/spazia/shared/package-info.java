/**
 * Núcleo transversal: errores RFC 9457, correlación, cabeceras seguras y verificación de Origin y anti-CSRF.
 * Dependencias permitidas según modules.md §3 (D-02, RNF-22); CP-03 las comprueba en cada build.
 */
@ApplicationModule(allowedDependencies = {})
package pe.edu.pucp.tesis.spazia.shared;

import org.springframework.modulith.ApplicationModule;
