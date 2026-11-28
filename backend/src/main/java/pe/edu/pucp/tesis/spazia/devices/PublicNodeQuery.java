package pe.edu.pucp.tesis.spazia.devices;

import java.util.Optional;
import java.util.UUID;

/** Nombre visible de un nodo para mensajes hacia terceros (SPEC-022 R10); nunca expone su identificador. */
public interface PublicNodeQuery {

    /** Alias visible del nodo, o vacío si no tiene. */
    Optional<String> label(UUID nodeId);
}
