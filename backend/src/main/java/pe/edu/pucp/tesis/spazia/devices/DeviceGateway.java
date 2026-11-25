package pe.edu.pucp.tesis.spazia.devices;

import java.util.UUID;

/**
 * Puerto hacia el registro de dispositivos de la nube (INV-15, DLT-028): desactivar el certificado de un nodo cortado. En este lote
 * lo cumple un doble en memoria; el adaptador de AWS IoT y la reactivación son de LOTE-F1-06.
 */
public interface DeviceGateway {

    void deactivateCertificate(UUID nodeId);
}
