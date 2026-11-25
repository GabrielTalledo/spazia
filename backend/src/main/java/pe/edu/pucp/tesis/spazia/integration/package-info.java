/**
 * API pública de lectura, claves de cliente y webhooks.
 * Dependencias permitidas según modules.md §3 (D-02, RNF-22); CP-03 las comprueba en cada build.
 */
@ApplicationModule(allowedDependencies = {"shared", "space", "audit", "telemetry", "occupancy", "booking", "alerting", "notification"})
package pe.edu.pucp.tesis.spazia.integration;

import org.springframework.modulith.ApplicationModule;
