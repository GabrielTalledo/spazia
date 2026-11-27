package pe.edu.pucp.tesis.spazia.space.internal;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuración del almacén de fotos (D-22, ADR-0013) bajo {@code spazia.photos}. Ningún valor es secreto: la clave privada de firma se
 * lee de Parameter Store por su nombre ({@code privateKeyParameter}) y nunca entra a la configuración ni al estado de la IaC.
 */
@ConfigurationProperties("spazia.photos")
record PhotoProperties(String storage, String bucket, String region, String baseUrl, String keyPairId,
        String privateKeyParameter) {
}
