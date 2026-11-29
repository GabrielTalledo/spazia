package pe.edu.pucp.tesis.spazia.devices.api;

import java.time.Instant;
import java.util.UUID;

/**
 * Salud de la flota (SPEC-027, FE-63) para reporting y assistant: cuántos nodos hay por estado y cuántos certificados
 * vencen pronto, sin exponer tablas de devices.
 */
public interface FleetHealth {

    /** Resumen de la flota; {@code spaceId} nulo significa toda la plataforma (solo admin). */
    Summary summary(UUID spaceId);

    /** Conteos por estado y certificados que vencen dentro de la ventana de aviso. */
    record Summary(int online, int degraded, int offline, int quarantined, int certificatesExpiringSoon, Instant computedAt) {
    }
}
