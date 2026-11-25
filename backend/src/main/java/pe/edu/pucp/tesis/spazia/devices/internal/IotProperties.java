package pe.edu.pucp.tesis.spazia.devices.internal;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Parámetros del adaptador de AWS IoT (D-07, decisión 1 del lote): punto de conexión de datos y de control, entorno del tópico de
 * órdenes y región. Sin punto de datos rige el doble en memoria.
 */
@ConfigurationProperties("spazia.iot")
record IotProperties(String dataEndpoint, String controlEndpoint, String environment, String region) {
}
