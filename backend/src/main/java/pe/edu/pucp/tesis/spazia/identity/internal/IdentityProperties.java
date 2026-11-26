package pe.edu.pucp.tesis.spazia.identity.internal;

import java.util.List;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Configuración de identidad (SPEC-003 R6, R11, R12; D-09). El secreto del cliente OIDC y las claves de cifrado se leen de variables
 * de entorno o del almacén de parámetros; nunca se versiona un valor. Los dominios y correos semilla son datos, no secretos.
 *
 * @param pendingMode {@code reject} (por defecto, sin crear fila) o {@code pending} (cuenta pendiente de aprobación; DLT-027)
 * @param totpKey clave AES-256 en base64 que cifra los secretos TOTP; vacía solo en desarrollo (se genera una por proceso)
 * @param stateKey clave HMAC en base64 de la cookie temporal del ingreso; vacía solo en desarrollo
 * @param seedDomains dominios permitidos que se siembran al crear el administrador semilla
 * @param seedEmails correos permitidos que se siembran al crear el administrador semilla
 */
@ConfigurationProperties(prefix = "spazia.identity")
public record IdentityProperties(
        String clientId,
        String clientSecret,
        String issuer,
        String authorizationEndpoint,
        String tokenEndpoint,
        String jwksUri,
        String redirectUri,
        String seedAdminEmail,
        String pendingMode,
        List<String> seedDomains,
        List<String> seedEmails,
        String totpKey,
        String stateKey,
        String totpIssuerLabel,
        boolean issueTestSessions,
        String testSessionsDir) {
}
