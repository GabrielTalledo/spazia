/**
 * API pública de lectura, claves de cliente y webhooks (RF-22, D-23, ADR-0021).
 * Dependencias permitidas según SPEC-022 §2.2 (D-02, RNF-22); CP-03 las comprueba en cada build. Solo notification escucha
 * su evento publicado WebhookDisabled; integration no depende de notification.
 */
@ApplicationModule(allowedDependencies = {"shared", "shared :: web", "space", "audit", "telemetry", "occupancy", "booking",
    "booking :: query", "alerting", "reporting", "scheduling", "devices", "identity"})
package pe.edu.pucp.tesis.spazia.integration;

import org.springframework.modulith.ApplicationModule;
