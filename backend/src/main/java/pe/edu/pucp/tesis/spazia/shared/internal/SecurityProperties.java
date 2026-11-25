package pe.edu.pucp.tesis.spazia.shared.internal;

import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Propiedades de seguridad del núcleo (SPEC-003 R9, R16). La cabecera secreta de la CDN se lee de
 * variables de entorno; nunca se versiona un valor.
 */
@ConfigurationProperties(prefix = "spazia.security")
public record SecurityProperties(
    String allowedOrigin,
    boolean originSecretEnabled,
    String originSecret,
    String originSecretPrevious) {}
