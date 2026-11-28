package pe.edu.pucp.tesis.spazia.devices.internal.instant;

import java.util.UUID;

/** Tópicos y prefijo de cliente de la vista instantánea (D-05, ADR-0023): siempre el tópico exacto, nunca comodines. */
final class SnapshotTopics {

    private SnapshotTopics() {
    }

    static String reply(String environment, UUID nodeId, UUID commandId) {
        return "tesis-spazia/" + environment + "/v1/" + nodeId + "/snapshots/" + commandId;
    }

    static String clientId(String environment, UUID commandId) {
        return "tesis-spazia-" + environment + "-snap-" + commandId;
    }
}
