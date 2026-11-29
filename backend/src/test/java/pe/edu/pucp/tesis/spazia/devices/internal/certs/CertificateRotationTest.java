package pe.edu.pucp.tesis.spazia.devices.internal.certs;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.Signature;
import java.security.spec.ECGenParameterSpec;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.Base64;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.context.ApplicationContext;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.test.context.event.ApplicationEvents;
import org.springframework.test.context.event.RecordApplicationEvents;
import pe.edu.pucp.tesis.spazia.devices.CertificateExpiring;
import pe.edu.pucp.tesis.spazia.devices.internal.InMemoryDeviceGateway;
import pe.edu.pucp.tesis.spazia.devices.internal.IngestDouble;
import pe.edu.pucp.tesis.spazia.devices.internal.models.JobsDouble;
import pe.edu.pucp.tesis.spazia.devices.internal.models.JobsGateway;
import pe.edu.pucp.tesis.spazia.scheduling.ScheduledTaskHandler.TaskContext;
import pe.edu.pucp.tesis.spazia.telemetry.IngestFixture;

/**
 * FE-54 / SPEC-027 R4 a R7 (ADR-0028, INV-12): el anterior se revoca solo tras el informe de conexión con el nuevo; si el nodo no
 * logra conectar, el nuevo se revoca y el anterior sigue activo; los avisos de vencimiento salen una vez por certificado y umbral.
 */
@SpringBootTest
@RecordApplicationEvents
class CertificateRotationTest {

    @Autowired
    JdbcClient jdbc;

    @Autowired
    RotationService rotations;

    @Autowired
    RotationWatch watch;

    @Autowired
    CertExpiryHandler expiry;

    @Autowired
    ApplicationContext context;

    @Autowired
    InMemoryDeviceGateway gateway;

    @Autowired
    JobsGateway jobs;

    @Autowired
    ApplicationEvents events;

    @Test
    @DisplayName("R5/R7: CSR válida → nuevo pending y anterior activo; tras certificate_rotated, anterior revoked:rotated y nuevo active")
    void rotationRevokesOldOnlyAfterReport() throws Exception {
        UUID node = node();
        String old = certificate(node, 300);
        CertificateStore.Rotation rotation = rotations.request(node, null);
        assertThat(JobsDouble.document(jobs, rotation.jobId())).hasValueSatisfying(d -> assertThat(d)
                .contains("\"operation\":\"rotate_certificate\"", "\"subject_cn\":\"" + node + "\""));

        assertThat(IngestDouble.process(context, csrMessage(node, rotation.rotationId(), csr(node)))).isNull();
        String fresh = column("new_certificate_id", rotation.rotationId());
        assertThat(column("status", rotation.rotationId())).isEqualTo("issued");
        assertThat(status(old)).isEqualTo("active");
        assertThat(status(fresh)).isEqualTo("pending");
        assertThat(gateway.issued()).anySatisfy(m -> assertThat(m).startsWith(node + "|").contains(fresh));
        assertThat(gateway.issued()).noneMatch(m -> m.contains("PRIVATE KEY"));
        assertThat(gateway.revoked()).doesNotContain(old);

        assertThat(IngestDouble.process(context, rotatedEvent(node, rotation.rotationId(), fresh))).isNull();
        assertThat(status(old)).isEqualTo("revoked:rotated");
        assertThat(status(fresh)).isEqualTo("active");
        assertThat(column("status", rotation.rotationId())).isEqualTo("succeeded");
        assertThat(gateway.revoked()).contains(old).doesNotContain(fresh);
    }

    @Test
    @DisplayName("R6/INV-12: fallo al conectar con el nuevo → rotación failed, nuevo revoked:rotation_failed, anterior sigue active")
    void connectFailureKeepsOldCertificate() throws Exception {
        UUID node = node();
        String old = certificate(node, 300);
        CertificateStore.Rotation rotation = rotations.request(node, null);
        IngestDouble.process(context, csrMessage(node, rotation.rotationId(), csr(node)));
        String fresh = column("new_certificate_id", rotation.rotationId());

        JobsDouble.report(jobs, rotation.jobId(), node, "FAILED", "connect_failed");
        watch.poll();
        assertThat(column("status", rotation.rotationId())).isEqualTo("failed");
        assertThat(column("failure_code", rotation.rotationId())).isEqualTo("connect_failed");
        assertThat(status(fresh)).isEqualTo("revoked:rotation_failed");
        assertThat(status(old)).isEqualTo("active");
        assertThat(gateway.revoked()).contains(fresh).doesNotContain(old);
    }

    @Test
    @DisplayName("INV-06: una CSR con CN de otro nodo cierra la rotación con csr_invalid y no emite certificado")
    void foreignCsrIsRejected() throws Exception {
        UUID node = node();
        String old = certificate(node, 300);
        CertificateStore.Rotation rotation = rotations.request(node, null);
        IngestDouble.process(context, csrMessage(node, rotation.rotationId(), csr(UUID.randomUUID())));
        assertThat(column("status", rotation.rotationId())).isEqualTo("failed");
        assertThat(column("failure_code", rotation.rotationId())).isEqualTo("csr_invalid");
        assertThat(column("new_certificate_id", rotation.rotationId())).isNull();
        assertThat(status(old)).isEqualTo("active");
    }

    @Test
    @DisplayName("R4: con 30 días restantes, dos corridas de cert_expiry dan un solo aviso y ninguna rotación preventiva")
    void expiryNoticeOncePerThreshold() {
        UUID node = node();
        String cert = certificate(node, 29);
        TaskContext context = new TaskContext(UUID.randomUUID(), UUID.randomUUID(), Optional.empty(), Instant.now(), 1,
                ZoneId.of("America/Lima"), Map.of());
        expiry.run(context);
        expiry.run(new TaskContext(UUID.randomUUID(), UUID.randomUUID(), Optional.empty(), Instant.now(), 1,
                ZoneId.of("America/Lima"), Map.of()));
        assertThat(events.stream(CertificateExpiring.class).filter(e -> e.nodeId().equals(node)))
                .singleElement().satisfies(e -> assertThat(e.thresholdDays()).isEqualTo(30));
        assertThat(jdbc.sql("SELECT array_to_string(notice_days_sent, ',') FROM node_certificate WHERE certificate_id = ?")
                .param(cert).query(String.class).single()).isEqualTo("30");
        assertThat(jdbc.sql("SELECT count(*) FROM certificate_rotation WHERE node_id = ?").param(node).query(Long.class).single())
                .isZero();
    }

    private UUID node() {
        IngestFixture fixture = new IngestFixture(jdbc);
        return fixture.node(fixture.space(1));
    }

    private String certificate(UUID node, int daysLeft) {
        String id = (UUID.randomUUID().toString() + UUID.randomUUID()).replace("-", "");
        jdbc.sql("""
                INSERT INTO node_certificate (certificate_id, node_id, status, not_before, not_after, activated_at)
                VALUES (:c, :n, 'active', now() - interval '30 days', now() + make_interval(days => :d), now())
                """).param("c", id).param("n", node).param("d", daysLeft).update();
        return id;
    }

    private String status(String certificate) {
        return jdbc.sql("SELECT status || coalesce(':' || revoke_reason, '') FROM node_certificate WHERE certificate_id = ?")
                .param(certificate).query(String.class).single();
    }

    private String column(String name, UUID rotation) {
        return jdbc.sql("SELECT " + name + " FROM certificate_rotation WHERE rotation_id = ?").param(rotation)
                .query((rs, i) -> rs.getString(1)).list().get(0);
    }

    private static String envelope(UUID node, String kind, String body) {
        String now = Instant.now().truncatedTo(ChronoUnit.SECONDS).toString();
        return """
                {"node_id":"%s","kind":"%s","received_at":%d,"v":1,"msg_id":"%s","sent_at":"%s","config_version":7,%s}
                """.formatted(node, kind, System.currentTimeMillis(), IngestFixture.uuid7(), now, body);
    }

    private static String csrMessage(UUID node, UUID rotation, String pem) {
        return envelope(node, "csr", "\"reason\":\"on_demand\",\"rotation_id\":\"%s\",\"csr_pem\":\"%s\""
                .formatted(rotation, pem.replace("\n", "\\n")));
    }

    private static String rotatedEvent(UUID node, UUID rotation, String certificate) {
        String now = Instant.now().truncatedTo(ChronoUnit.SECONDS).toString();
        return envelope(node, "event", """
                "reason":"on_change","code":"certificate_rotated","ts":"%s","detail":{"rotation_id":"%s","certificate_id":"%s"}"""
                .formatted(now, rotation, certificate));
    }

    /** CSR PKCS#10 real (RFC 2986) con clave EC P-256 y CN = {@code cn}, firmada con ECDSA-SHA256; la clave privada no sale de aquí. */
    private static String csr(UUID cn) throws Exception {
        KeyPairGenerator generator = KeyPairGenerator.getInstance("EC");
        generator.initialize(new ECGenParameterSpec("secp256r1"));
        KeyPair pair = generator.generateKeyPair();
        byte[] cnOid = {0x06, 0x03, 0x55, 0x04, 0x03};
        byte[] name = der(0x30, der(0x31, der(0x30, cnOid, der(0x0C, cn.toString().getBytes(StandardCharsets.UTF_8)))));
        byte[] info = der(0x30, new byte[] {0x02, 0x01, 0x00}, name, pair.getPublic().getEncoded(), new byte[] {(byte) 0xA0, 0x00});
        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(pair.getPrivate());
        signer.update(info);
        byte[] ecdsaSha256 = {0x06, 0x08, 0x2A, (byte) 0x86, 0x48, (byte) 0xCE, 0x3D, 0x04, 0x03, 0x02};
        byte[] request = der(0x30, info, der(0x30, ecdsaSha256), der(0x03, new byte[] {0x00}, signer.sign()));
        return "-----BEGIN CERTIFICATE REQUEST-----\n" + Base64.getMimeEncoder(64, new byte[] {'\n'}).encodeToString(request)
                + "\n-----END CERTIFICATE REQUEST-----\n";
    }

    private static byte[] der(int tag, byte[]... parts) {
        ByteArrayOutputStream content = new ByteArrayOutputStream();
        for (byte[] part : parts) {
            content.writeBytes(part);
        }
        int length = content.size();
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.write(tag);
        if (length < 0x80) {
            out.write(length);
        } else if (length < 0x100) {
            out.write(0x81);
            out.write(length);
        } else {
            out.write(0x82);
            out.write(length >> 8);
            out.write(length & 0xFF);
        }
        out.writeBytes(content.toByteArray());
        return out.toByteArray();
    }
}
