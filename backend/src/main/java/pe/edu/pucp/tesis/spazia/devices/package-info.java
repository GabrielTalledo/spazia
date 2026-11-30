/**
 * Nodos, órdenes, configuración, despliegues e ingreso de mensajes del nodo.
 * Dependencias permitidas según modules.md §3 (D-02, RNF-22); CP-03 las comprueba en cada build.
 */
@ApplicationModule(allowedDependencies = {"shared", "shared :: web", "shared :: metrics", "space", "audit", "scheduling"})
package pe.edu.pucp.tesis.spazia.devices;

import org.springframework.modulith.ApplicationModule;
