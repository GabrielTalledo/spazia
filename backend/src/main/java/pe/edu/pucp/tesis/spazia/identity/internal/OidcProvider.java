package pe.edu.pucp.tesis.spazia.identity.internal;

import java.io.IOException;
import java.math.BigInteger;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.PublicKey;
import java.security.Signature;
import java.security.spec.RSAPublicKeySpec;
import java.time.Clock;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Cliente OIDC de código de autorización con PKCE (SPEC-003 R6, D-09): canjea el código y valida la firma RS256 con las llaves públicas
 * del proveedor, el emisor, la audiencia, el vencimiento, el {@code nonce} y {@code email_verified}. Usa solo el JDK. El secreto del
 * cliente viene de la configuración (variable de entorno), nunca del código.
 */
@Component
class OidcProvider implements IdentityProvider {

    private static final long SKEW_SECONDS = 60;
    private static final long JWKS_TTL_MILLIS = Duration.ofHours(1).toMillis();
    private static final long JWKS_MIN_REFRESH_MILLIS = 60_000;

    private final IdentityProperties props;
    private final JsonMapper mapper;
    private final Clock clock;
    private volatile Map<String, PublicKey> keys = Map.of();
    private volatile long keysLoadedAt;

    OidcProvider(IdentityProperties props, JsonMapper mapper, Clock clock) {
        this.props = props;
        this.mapper = mapper;
        this.clock = clock;
    }

    @Override
    public URI authorizationUri(String state, String nonce, String codeChallenge) {
        return URI.create(props.authorizationEndpoint() + "?response_type=code&scope=" + enc("openid email profile")
                + "&client_id=" + enc(props.clientId()) + "&redirect_uri=" + enc(props.redirectUri())
                + "&state=" + enc(state) + "&nonce=" + enc(nonce)
                + "&code_challenge=" + enc(codeChallenge) + "&code_challenge_method=S256");
    }

    @Override
    public Claims exchange(String code, String codeVerifier, String expectedNonce) {
        if (props.clientSecret() == null || props.clientSecret().isBlank()) {
            throw new LoginException("El cliente OIDC no tiene secreto configurado");
        }
        String body = "grant_type=authorization_code&code=" + enc(code) + "&redirect_uri=" + enc(props.redirectUri())
                + "&client_id=" + enc(props.clientId()) + "&client_secret=" + enc(props.clientSecret())
                + "&code_verifier=" + enc(codeVerifier);
        JsonNode response = readTree(send(props.tokenEndpoint(), body));
        String idToken = response.path("id_token").asString("");
        if (idToken.isEmpty()) {
            throw new LoginException("El proveedor no devolvió token de identidad");
        }
        return verify(idToken, expectedNonce);
    }

    /** Valida el token de identidad. Visible al paquete para probar con un proveedor doble (CP-28). */
    Claims verify(String jwt, String expectedNonce) {
        String[] parts = jwt.split("\\.");
        if (parts.length != 3) {
            throw new LoginException("Token con formato inválido");
        }
        JsonNode header = readTree(b64(parts[0]));
        if (!"RS256".equals(header.path("alg").asString(""))) {
            throw new LoginException("Algoritmo de firma no admitido");
        }
        PublicKey key = key(header.path("kid").asString(""));
        try {
            Signature sig = Signature.getInstance("SHA256withRSA");
            sig.initVerify(key);
            sig.update((parts[0] + "." + parts[1]).getBytes(StandardCharsets.US_ASCII));
            if (!sig.verify(b64(parts[2]))) {
                throw new LoginException("Firma inválida");
            }
        } catch (GeneralSecurityException e) {
            throw new LoginException("Firma inválida");
        }
        JsonNode c = readTree(b64(parts[1]));
        if (!props.issuer().equals(c.path("iss").asString(""))) {
            throw new LoginException("Emisor inesperado");
        }
        JsonNode aud = c.path("aud");
        boolean audOk = aud.isArray() ? aud.valueStream().anyMatch(a -> props.clientId().equals(a.asString("")))
                : props.clientId().equals(aud.asString(""));
        if (!audOk) {
            throw new LoginException("Audiencia inesperada");
        }
        if (c.path("exp").asLong(0) + SKEW_SECONDS < clock.instant().getEpochSecond()) {
            throw new LoginException("Token vencido");
        }
        if (expectedNonce == null || !expectedNonce.equals(c.path("nonce").asString(""))) {
            throw new LoginException("Nonce distinto");
        }
        boolean verified = c.path("email_verified").asBoolean(false) || "true".equals(c.path("email_verified").asString(""));
        String sub = c.path("sub").asString("");
        String email = c.path("email").asString("").toLowerCase(Locale.ROOT);
        if (sub.isEmpty() || email.isEmpty()) {
            throw new LoginException("Token sin identidad");
        }
        String hd = c.path("hd").asString("").toLowerCase(Locale.ROOT);
        return new Claims(props.issuer(), sub, email, verified, hd.isEmpty() ? null : hd, c.path("name").asString(""));
    }

    private PublicKey key(String kid) {
        long now = clock.millis();
        if (keys.isEmpty() || now - keysLoadedAt > JWKS_TTL_MILLIS) {
            loadKeys(now);
        }
        PublicKey key = keys.get(kid);
        if (key == null && now - keysLoadedAt > JWKS_MIN_REFRESH_MILLIS) {
            loadKeys(now);
            key = keys.get(kid);
        }
        if (key == null) {
            throw new LoginException("Llave de firma desconocida");
        }
        return key;
    }

    private synchronized void loadKeys(long now) {
        JsonNode set = readTree(send(props.jwksUri(), null));
        Map<String, PublicKey> loaded = new HashMap<>();
        try {
            KeyFactory rsa = KeyFactory.getInstance("RSA");
            for (JsonNode k : set.path("keys")) {
                if ("RSA".equals(k.path("kty").asString(""))) {
                    loaded.put(k.path("kid").asString(""), rsa.generatePublic(new RSAPublicKeySpec(
                            new BigInteger(1, b64(k.path("n").asString(""))), new BigInteger(1, b64(k.path("e").asString(""))))));
                }
            }
        } catch (GeneralSecurityException e) {
            throw new LoginException("No se pudieron leer las llaves del proveedor");
        }
        keys = Map.copyOf(loaded);
        keysLoadedAt = now;
    }

    /** GET sin cuerpo o POST de formulario con {@code HttpURLConnection}: no abre selectores y falla de forma acotada. */
    private byte[] send(String url, String formBody) {
        java.net.HttpURLConnection c = null;
        try {
            c = (java.net.HttpURLConnection) URI.create(url).toURL().openConnection();
            c.setConnectTimeout(5_000);
            c.setReadTimeout(10_000);
            if (formBody != null) {
                c.setRequestMethod("POST");
                c.setDoOutput(true);
                c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
                c.getOutputStream().write(formBody.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            }
            if (c.getResponseCode() / 100 != 2) {
                throw new LoginException("El proveedor respondió " + c.getResponseCode());
            }
            return c.getInputStream().readAllBytes();
        } catch (IOException e) {
            throw new LoginException("El proveedor no respondió");
        } finally {
            if (c != null) {
                c.disconnect();
            }
        }
    }

    private JsonNode readTree(byte[] bytes) {
        try {
            return mapper.readTree(bytes);
        } catch (RuntimeException e) {
            throw new LoginException("Respuesta con formato inválido");
        }
    }

    private static byte[] b64(String s) {
        try {
            return Base64.getUrlDecoder().decode(s);
        } catch (IllegalArgumentException e) {
            throw new LoginException("Token con formato inválido");
        }
    }

    private static String enc(String s) {
        return URLEncoder.encode(s, StandardCharsets.UTF_8);
    }
}
