/**
 * Entrega por canal, bandeja y avisos públicos.
 * Dependencias permitidas según modules.md §3 (D-02, RNF-22); CP-03 las comprueba en cada build.
 */
@ApplicationModule(allowedDependencies = {"shared", "shared :: web", "space", "audit", "identity", "alerting", "alerting :: query", "booking", "reporting", "operations", "scheduling", "assistant", "assistant :: api", "devices", "occupancy"})
package pe.edu.pucp.tesis.spazia.notification;

import org.springframework.modulith.ApplicationModule;
