/**
 * Tablero de tareas de operación.
 * Dependencias permitidas según modules.md §3 (D-02, RNF-22); CP-03 las comprueba en cada build.
 */
@ApplicationModule(allowedDependencies = {"shared", "shared :: web", "space", "audit", "identity", "alerting", "devices", "devices :: api", "scheduling", "assistant", "assistant :: api"})
package pe.edu.pucp.tesis.spazia.operations;

import org.springframework.modulith.ApplicationModule;
