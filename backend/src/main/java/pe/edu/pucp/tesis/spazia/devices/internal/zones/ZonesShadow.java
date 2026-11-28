package pe.edu.pucp.tesis.spazia.devices.internal.zones;

import java.util.Optional;
import java.util.UUID;

/** Shadow con nombre {@code zones} de un nodo (ADR-0024 P1); el Shadow {@code config} sigue en {@code DeviceGateway}. */
interface ZonesShadow {

    String NAME = "zones";

    Optional<String> read(UUID nodeId);

    void write(UUID nodeId, String document);
}
