package pe.edu.pucp.tesis.spazia.devices.internal.models;

import java.time.Duration;
import org.springframework.boot.context.properties.ConfigurationProperties;

/** Configuración de modelos y agentes firmados (SPEC-023 §2.1 H, D-07). Sin depósito o sin IoT rigen los dobles en memoria. */
@ConfigurationProperties("spazia.devices.models")
record ModelProperties(String bucket, String bucketPrefix, String region, Duration uploadUrlTtl, String signingPublicKey,
                       String signingPublicKeyParameter, Jobs jobs) {

    record Jobs(String accountId, String presignRoleArn, Duration presignTtl, Duration inProgressTimeout, double abortThreshold,
                int minExecutedForAbort) {
    }
}
