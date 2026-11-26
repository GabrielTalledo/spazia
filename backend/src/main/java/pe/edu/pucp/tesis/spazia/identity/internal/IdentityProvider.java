package pe.edu.pucp.tesis.spazia.identity.internal;

import java.net.URI;

/**
 * Puerto del proveedor OIDC (SPEC-003 §2.2, D-09): Google en producción, un doble local en CP-28. Los tokens del proveedor se
 * validan y se descartan dentro del adaptador; al núcleo solo llegan las afirmaciones ya verificadas.
 */
interface IdentityProvider {

    /** Afirmaciones verificadas del token de identidad; {@code hostedDomain} es la reclamación {@code hd} (puede faltar). */
    record Claims(String issuer, String subject, String email, boolean emailVerified, String hostedDomain, String name) {
    }

    /** Falla de validación del ingreso: firma, emisor, audiencia, vencimiento, nonce o correo no verificado. */
    class LoginException extends RuntimeException {
        LoginException(String message) {
            super(message);
        }
    }

    URI authorizationUri(String state, String nonce, String codeChallenge);

    Claims exchange(String code, String codeVerifier, String expectedNonce);
}
