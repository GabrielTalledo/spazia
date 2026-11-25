package pe.edu.pucp.tesis.spazia.devices.internal;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.devices.DeviceGateway;

/**
 * Doble en memoria de {@link DeviceGateway} (decisión 12 del lote): guarda los nodos cuyo certificado se pidió desactivar. Lo
 * reemplaza el adaptador de AWS IoT en LOTE-F1-06.
 */
@Component
public class InMemoryDeviceGateway implements DeviceGateway {

    private final List<UUID> deactivated = new CopyOnWriteArrayList<>();

    @Override
    public void deactivateCertificate(UUID nodeId) {
        deactivated.add(nodeId);
    }

    /** Llamadas recibidas, en orden. */
    public List<UUID> deactivated() {
        return List.copyOf(deactivated);
    }
}
