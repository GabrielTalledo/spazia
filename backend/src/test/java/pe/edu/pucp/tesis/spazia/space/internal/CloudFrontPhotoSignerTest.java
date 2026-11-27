package pe.edu.pucp.tesis.spazia.space.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.Signature;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;

/** Firma de URL de la CDN para fotos (D-22, ADR-0013): la firma valida con la clave pública y se rechaza lo que no es media/. */
class CloudFrontPhotoSignerTest {

    private final KeyPair keys = CloudFrontPhotoSignerTestKeys.pair();

    @Test
    void signedUrlVerifiesWithPublicKeyAndCannedPolicy() throws Exception {
        CloudFrontPhotoSigner signer = new CloudFrontPhotoSigner("https://d111.cloudfront.net/", "K2ABC",
                CloudFrontPhotoSigner.parsePrivateKey(CloudFrontPhotoSignerTestKeys.pem()));
        Instant expires = Instant.now().plus(1, ChronoUnit.HOURS).truncatedTo(ChronoUnit.SECONDS);
        String key = "media/s1/p1/thumb.jpg";

        URI url = URI.create(signer.sign(key, expires));

        assertThat(url.getScheme() + "://" + url.getHost() + url.getPath()).isEqualTo("https://d111.cloudfront.net/" + key);
        Map<String, String> q = new HashMap<>();
        for (String pair : url.getRawQuery().split("&")) {
            String[] kv = pair.split("=", 2);
            q.put(kv[0], kv[1]);
        }
        assertThat(q).containsEntry("Key-Pair-Id", "K2ABC").containsEntry("Expires", Long.toString(expires.getEpochSecond()));
        String policy = "{\"Statement\":[{\"Resource\":\"https://d111.cloudfront.net/" + key
                + "\",\"Condition\":{\"DateLessThan\":{\"AWS:EpochTime\":" + expires.getEpochSecond() + "}}}]}";
        byte[] sig = Base64.getDecoder().decode(q.get("Signature").replace('-', '+').replace('_', '=').replace('~', '/'));
        Signature verifier = Signature.getInstance("SHA1withRSA");
        verifier.initVerify(keys.getPublic());
        verifier.update(policy.getBytes(StandardCharsets.UTF_8));
        assertThat(verifier.verify(sig)).isTrue();
    }

    @Test
    void rejectsOriginalsExpiredDatesInsecureBaseAndPkcs1Keys() {
        CloudFrontPhotoSigner signer = new CloudFrontPhotoSigner("https://d111.cloudfront.net", "K2ABC", keys.getPrivate());
        Instant later = Instant.now().plus(1, ChronoUnit.HOURS);

        assertThatThrownBy(() -> signer.sign("incoming/s1/p1", later)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> signer.sign("media/../incoming/s1/p1", later)).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> signer.sign("media/s1/p1/thumb.jpg", Instant.now().minusSeconds(1)))
                .isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> new CloudFrontPhotoSigner("http://d111.cloudfront.net", "K2ABC", keys.getPrivate()))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> new CloudFrontPhotoSigner("https://d111.cloudfront.net", " ", keys.getPrivate()))
                .isInstanceOf(IllegalStateException.class);
        assertThatThrownBy(() -> CloudFrontPhotoSigner.parsePrivateKey("-----" + "BEGIN RSA " + "PRIVATE KEY-----\nAAAA\n-----" + "END RSA " + "PRIVATE KEY-----"))
                .isInstanceOf(IllegalStateException.class).hasMessageContaining("PKCS#8");
    }
}
