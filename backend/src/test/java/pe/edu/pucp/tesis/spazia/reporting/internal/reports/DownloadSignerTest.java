package pe.edu.pucp.tesis.spazia.reporting.internal.reports;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import software.amazon.awssdk.regions.Region;

/**
 * SPEC-020 R13 y T8 (SR-12): el firmador real de S3 fija la disposición de descarga y el tipo de contenido, con vigencia de 15 min.
 * Firmar es un cálculo local: no hay llamada a la nube; las credenciales son ficticias y se restauran al final.
 */
class DownloadSignerTest {

    @Test
    @DisplayName("La URL firmada lleva response-content-disposition, response-content-type y vence en 900 s")
    void presignedUrlCarriesDispositionTypeAndShortExpiry() throws Exception {
        String key = System.getProperty("aws.accessKeyId");
        String secret = System.getProperty("aws.secretAccessKey");
        System.setProperty("aws.accessKeyId", "AKIDEXAMPLE");
        System.setProperty("aws.secretAccessKey", "ficticia-solo-para-firmar");
        try (ReportStorageConfig.S3 signer = new ReportStorageConfig.S3("tesis-spazia-test-reports", Region.US_EAST_1)) {
            String url = signer.presignGet("reports/r1.pdf", Duration.ofMinutes(15),
                    "attachment; filename=\"Reporte semanal.pdf\"", "application/pdf");

            String decoded = URLDecoder.decode(url, StandardCharsets.UTF_8);
            assertThat(decoded).contains("response-content-disposition=attachment; filename=\"Reporte semanal.pdf\"")
                    .contains("response-content-type=application/pdf").contains("X-Amz-Expires=900");
        } finally {
            restore("aws.accessKeyId", key);
            restore("aws.secretAccessKey", secret);
        }
    }

    private static void restore(String name, String value) {
        if (value == null) {
            System.clearProperty(name);
        } else {
            System.setProperty(name, value);
        }
    }
}
