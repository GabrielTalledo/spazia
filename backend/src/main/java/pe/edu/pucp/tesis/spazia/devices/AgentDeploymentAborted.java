package pe.edu.pucp.tesis.spazia.devices;

import java.util.UUID;

/** Evento: un despliegue del agente se abortó (FE-57, SPEC-027 R9, R11); {@code reason} es failure_ratio, manual o timeout. */
public record AgentDeploymentAborted(UUID deploymentId, String reason) {
}
