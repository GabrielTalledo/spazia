package pe.edu.pucp.tesis.spazia.devices;

import java.util.Optional;
import java.util.UUID;

/**
 * Puerto hacia el registro de dispositivos de la nube (D-07, INV-15, RNF-12, DLT-028): Shadow {@code config}, publicación de órdenes y
 * estado del certificado de un nodo. El adaptador de AWS IoT lo cumple en la nube; un doble en memoria, en pruebas y en local. El núcleo
 * no crea ni borra things, políticas ni certificados: solo cambia el estado del certificado y escribe lo mínimo del nodo.
 */
public interface DeviceGateway {

    /** Desactiva el certificado del nodo (corte, INV-15). */
    void deactivateCertificate(UUID nodeId);

    /** Reactiva el certificado del nodo (reactivación manual de un nodo cortado, DLT-028). */
    void activateCertificate(UUID nodeId);

    /** Documento completo del Shadow {@code config}; vacío si el nodo aún no tiene ninguno. */
    Optional<String> readConfigShadow(UUID nodeId);

    /** Escribe el Shadow {@code config} con el documento {@code {"state":{"desired":…}}} tal como se envía (≤ 8 KB, D-07). */
    void writeConfigShadow(UUID nodeId, String document);

    /**
     * Como {@link #writeConfigShadow(UUID, String)}, pero atómica: IoT Core rechaza la escritura si la versión del Shadow ya no es
     * {@code expectedShadowVersion} (0 si no existe). Lanza {@link ShadowVersionConflictException} en ese caso (AUD-F1-15).
     */
    void writeConfigShadow(UUID nodeId, String document, long expectedShadowVersion);

    /** Publica una orden al tópico de órdenes del nodo con QoS 1 (D-07). */
    void publishCommand(UUID nodeId, String message);

    /** Revoca un certificado por su identificador ({@code UpdateCertificate} a {@code REVOKED}; baja y rotación, ADR-0028). */
    void revokeCertificate(String certificateId);

    /** Publica {@code cert-issued.v1} en {@code tesis-spazia/<entorno>/v1/<node_id>/cert/issued} con QoS 1 (ADR-0028 paso 4). */
    void publishCertificateIssued(UUID nodeId, String message);
}
