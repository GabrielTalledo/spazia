package pe.edu.pucp.tesis.spazia.devices.internal.instant;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.function.Supplier;
import software.amazon.awssdk.auth.credentials.AwsCredentials;
import software.amazon.awssdk.auth.credentials.AwsCredentialsProvider;
import software.amazon.awssdk.auth.credentials.AwsSessionCredentials;
import software.amazon.awssdk.http.SdkHttpMethod;
import software.amazon.awssdk.http.SdkHttpRequest;
import software.amazon.awssdk.http.auth.aws.signer.AwsV4FamilyHttpSigner;
import software.amazon.awssdk.http.auth.aws.signer.AwsV4HttpSigner;
import software.amazon.awssdk.http.auth.spi.signer.HttpSigner;
import software.amazon.awssdk.identity.spi.AwsCredentialsIdentity;

/**
 * URL {@code wss://<punto de datos>/mqtt} firmada con SigV4 en la consulta para el canal MQTT de IoT Core (ADR-0024). Las credenciales
 * son las del rol de la instancia; el token de sesión se agrega después de firmar, como exige el servicio.
 */
final class IotWebSocketUrlSigner implements Supplier<URI> {

    private static final String SERVICE = "iotdevicegateway";
    private static final Duration VALIDITY = Duration.ofMinutes(5);

    private final String host;
    private final String region;
    private final AwsCredentialsProvider credentials;
    private final Clock clock;

    IotWebSocketUrlSigner(String endpoint, String region, AwsCredentialsProvider credentials, Clock clock) {
        this.host = URI.create(endpoint.contains("://") ? endpoint : "https://" + endpoint).getHost();
        this.region = region;
        this.credentials = credentials;
        this.clock = clock;
    }

    @Override
    public URI get() {
        AwsCredentials current = credentials.resolveCredentials();
        AwsCredentialsIdentity signingKey = AwsCredentialsIdentity.create(current.accessKeyId(), current.secretAccessKey());
        SdkHttpRequest request = SdkHttpRequest.builder().method(SdkHttpMethod.GET).protocol("https").host(host).encodedPath("/mqtt").build();
        String query = AwsV4HttpSigner.create()
                .sign(r -> r.identity(signingKey).request(request)
                        .putProperty(AwsV4FamilyHttpSigner.SERVICE_SIGNING_NAME, SERVICE)
                        .putProperty(AwsV4HttpSigner.REGION_NAME, region)
                        .putProperty(AwsV4FamilyHttpSigner.AUTH_LOCATION, AwsV4FamilyHttpSigner.AuthLocation.QUERY_STRING)
                        .putProperty(AwsV4FamilyHttpSigner.EXPIRATION_DURATION, VALIDITY)
                        .putProperty(HttpSigner.SIGNING_CLOCK, clock))
                .request().encodedQueryParameters().orElseThrow();
        if (current instanceof AwsSessionCredentials session) {
            query += "&X-Amz-Security-Token=" + URLEncoder.encode(session.sessionToken(), StandardCharsets.UTF_8);
        }
        return URI.create("wss://" + host + "/mqtt?" + query);
    }
}
