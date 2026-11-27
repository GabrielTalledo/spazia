package pe.edu.pucp.tesis.spazia.space.internal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;
import software.amazon.awssdk.auth.credentials.AwsBasicCredentials;
import software.amazon.awssdk.auth.credentials.StaticCredentialsProvider;
import software.amazon.awssdk.core.ResponseBytes;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.regions.Region;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.DeleteObjectRequest;
import software.amazon.awssdk.services.s3.model.DeleteObjectResponse;
import software.amazon.awssdk.services.s3.model.GetObjectRequest;
import software.amazon.awssdk.services.s3.model.GetObjectResponse;
import software.amazon.awssdk.services.s3.model.HeadObjectRequest;
import software.amazon.awssdk.services.s3.model.HeadObjectResponse;
import software.amazon.awssdk.services.s3.model.NoSuchKeyException;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;
import software.amazon.awssdk.services.s3.model.PutObjectResponse;
import software.amazon.awssdk.services.s3.presigner.S3Presigner;
import software.amazon.awssdk.services.ssm.SsmClient;
import software.amazon.awssdk.services.ssm.model.GetParameterRequest;
import software.amazon.awssdk.services.ssm.model.GetParameterResponse;
import software.amazon.awssdk.services.ssm.model.Parameter;

/**
 * Adaptador de S3 y su selección (D-22, ADR-0013) sin AWS real: dobles en memoria de S3 y Parameter Store; la prefirma se calcula en
 * local con credenciales ficticias.
 */
class S3PhotoStorageTest {

    private static final StaticCredentialsProvider FAKE = StaticCredentialsProvider.create(AwsBasicCredentials.create("AKIDTEST", "test"));

    /** S3 en memoria: solo las operaciones que usa el adaptador. */
    static final class MemoryS3 implements S3Client {
        final Map<String, byte[]> objects = new HashMap<>();

        @Override
        public HeadObjectResponse headObject(HeadObjectRequest r) {
            byte[] data = objects.get(r.key());
            if (data == null) {
                throw NoSuchKeyException.builder().statusCode(404).build();
            }
            return HeadObjectResponse.builder().contentLength((long) data.length).build();
        }

        @Override
        public ResponseBytes<GetObjectResponse> getObjectAsBytes(GetObjectRequest r) {
            return ResponseBytes.fromByteArray(GetObjectResponse.builder().build(), objects.get(r.key()));
        }

        @Override
        public PutObjectResponse putObject(PutObjectRequest r, RequestBody body) {
            try (var in = body.contentStreamProvider().newStream()) {
                objects.put(r.key(), in.readAllBytes());
            } catch (IOException e) {
                throw new UncheckedIOException(e);
            }
            return PutObjectResponse.builder().build();
        }

        @Override
        public DeleteObjectResponse deleteObject(DeleteObjectRequest r) {
            objects.remove(r.key());
            return DeleteObjectResponse.builder().build();
        }

        @Override
        public String serviceName() {
            return "s3";
        }

        @Override
        public void close() {
        }
    }

    private static S3PhotoStorage storage(MemoryS3 s3) {
        S3Presigner presigner = S3Presigner.builder().region(Region.US_EAST_1).credentialsProvider(FAKE).build();
        CloudFrontPhotoSigner signer = new CloudFrontPhotoSigner("https://d111.cloudfront.net", "K2ABC",
                CloudFrontPhotoSignerTestKeys.privateKey());
        return new S3PhotoStorage(s3, presigner, "tesis-spazia-dev-photos", signer);
    }

    @Test
    void presignsShortPutToIncomingAndKeepsVariantsUnderMedia() {
        MemoryS3 s3 = new MemoryS3();
        S3PhotoStorage storage = storage(s3);

        PhotoStorage.Upload up = storage.presignPut("incoming/s1/p1", "image/jpeg", 1234, Duration.ofMinutes(5));
        assertThat(up.url()).startsWith("https://tesis-spazia-dev-photos.s3.").contains("incoming/s1/p1").contains("X-Amz-Expires=300");
        assertThat(up.headers().keySet()).noneMatch("host"::equalsIgnoreCase);
        assertThat(up.headers()).anySatisfy((name, value) -> {
            assertThat(name).isEqualToIgnoringCase("content-type");
            assertThat(value).isEqualTo("image/jpeg");
        });
        assertThatThrownBy(() -> storage.presignPut("media/s1/p1/thumb.jpg", "image/jpeg", 1, Duration.ofMinutes(5)))
                .isInstanceOf(IllegalArgumentException.class);

        s3.objects.put("incoming/s1/p1", new byte[] {1, 2, 3});
        assertThat(storage.size("incoming/s1/p1")).contains(3L);
        assertThat(storage.size("incoming/s1/none")).isEmpty();
        assertThat(storage.read("incoming/s1/p1")).containsExactly(1, 2, 3);
        storage.write("media/s1/p1/thumb.jpg", new byte[] {9});
        assertThat(s3.objects).containsKey("media/s1/p1/thumb.jpg");
        assertThatThrownBy(() -> storage.write("incoming/s1/p1", new byte[] {9})).isInstanceOf(IllegalArgumentException.class);
        storage.delete("incoming/s1/p1");
        assertThat(s3.objects).doesNotContainKey("incoming/s1/p1");
        assertThat(storage.signedUrl("media/s1/p1/thumb.jpg", Instant.now().plusSeconds(600)))
                .startsWith("https://d111.cloudfront.net/media/s1/p1/thumb.jpg?").contains("Key-Pair-Id=K2ABC");
    }

    @Test
    void selectsAdapterByPropertyAndRefusesIncompleteCloudConfiguration() {
        SsmClient ssm = new SsmClient() {
            @Override
            public GetParameterResponse getParameter(GetParameterRequest r) {
                assertThat(r.withDecryption()).isTrue();
                return GetParameterResponse.builder()
                        .parameter(Parameter.builder().name(r.name()).value(CloudFrontPhotoSignerTestKeys.pem()).build()).build();
            }

            @Override
            public String serviceName() {
                return "ssm";
            }

            @Override
            public void close() {
            }
        };
        ApplicationContextRunner runner = new ApplicationContextRunner().withUserConfiguration(LocalPhotoStorage.class, S3PhotoConfig.class)
                .withBean(SsmClient.class, () -> ssm);
        String[] cloud = {"spazia.photos.storage=s3", "spazia.photos.bucket=tesis-spazia-dev-photos", "spazia.photos.region=us-east-1",
                "spazia.photos.base-url=https://d111.cloudfront.net", "spazia.photos.key-pair-id=K2ABC",
                "spazia.photos.private-key-parameter=/tesis-spazia/dev/photos/signing-private-key"};

        runner.run(ctx -> assertThat(ctx).hasSingleBean(PhotoStorage.class).getBean(PhotoStorage.class)
                .isInstanceOf(LocalPhotoStorage.class));
        runner.withPropertyValues(cloud).run(ctx -> assertThat(ctx).hasSingleBean(PhotoStorage.class)
                .getBean(PhotoStorage.class).isInstanceOf(S3PhotoStorage.class));
        runner.withPropertyValues(cloud).withPropertyValues("spazia.photos.key-pair-id=").run(ctx -> assertThat(ctx).hasFailed());
        runner.withPropertyValues(cloud).withPropertyValues("spazia.photos.bucket=").run(ctx -> assertThat(ctx).hasFailed());
    }
}
