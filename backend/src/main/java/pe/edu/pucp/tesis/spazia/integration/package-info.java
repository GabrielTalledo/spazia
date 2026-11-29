/**
 * API pública de lectura, claves de cliente y webhooks (RF-22, D-23, ADR-0021).
 * Dependencias permitidas según SPEC-022 §2.2 (D-02, RNF-22); CP-03 las comprueba en cada build. No publica API: ningún
 * módulo depende de integration, y su aviso de webhook deshabilitado viaja como shared.WebhookDisabled.
 */
@ApplicationModule(allowedDependencies = {"shared", "shared :: web", "space", "audit", "telemetry", "occupancy", "booking",
    "booking :: query", "alerting", "reporting", "reporting :: api", "scheduling", "devices", "identity"})
package pe.edu.pucp.tesis.spazia.integration;

import org.springframework.modulith.ApplicationModule;
