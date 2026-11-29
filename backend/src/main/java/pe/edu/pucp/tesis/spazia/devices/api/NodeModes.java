package pe.edu.pucp.tesis.spazia.devices.api;

import java.util.Optional;
import java.util.UUID;

/**
 * Modo de operación del nodo (SPEC-027, FE-66): normal, evento o mantenimiento (R14,
 * {@code ck_node_mode}), con su perfil en {@code node_mode_profile}.
 * operations pone el nodo en mantenimiento al abrir una sesión; el cambio viaja por la sombra del dispositivo.
 */
public interface NodeModes {

    /** Modo vigente del nodo; vacío si el nodo no existe. */
    Optional<Mode> current(UUID nodeId);

    /** Pide el cambio de modo por la sombra con la identidad de quien actúa; idempotente si ya está en ese modo. */
    void request(UUID actorId, UUID nodeId, Mode mode, String reason);

    /** Modos; el código coincide con {@code node.mode}. */
    enum Mode { NORMAL, EVENT, MAINTENANCE }
}
