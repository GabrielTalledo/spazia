package pe.edu.pucp.tesis.spazia.devices.internal;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.shared.Cursor;

/**
 * Alta guiada del nodo (FE-52, RNF-10, ADR-0014): registro, certificado desde la CSR, política, asignación y espera de la primera
 * publicación, con el paso a la vista en {@code node_onboarding}. La primera publicación la cierra {@link LinkService}; sin ella en 15
 * minutos el barrido deja el alta en {@code failed}. La clave privada nunca pasa por aquí.
 */
@Component
class OnboardingService {

    static final Duration FIRST_PUBLISH_LIMIT = Duration.ofMinutes(15);
    private static final Logger LOG = LoggerFactory.getLogger(OnboardingService.class);
    private static final String SELECT = """
            SELECT o.node_onboarding_id, o.node_id, a.space_id, o.status, o.step, o.error_code, o.started_at, o.first_published_at,
                   o.finished_at
            FROM node_onboarding o
            LEFT JOIN node_assignment a ON a.node_id = o.node_id AND a.valid @> now()
            """;

    private final JdbcClient jdbc;
    private final NodeStore nodes;
    private final NodeProvisioner provisioner;
    private final TransactionTemplate transaction;
    private final Clock clock;

    OnboardingService(JdbcClient jdbc, NodeStore nodes, NodeProvisioner provisioner, TransactionTemplate transaction, Clock clock) {
        this.jdbc = jdbc;
        this.nodes = nodes;
        this.provisioner = provisioner;
        this.transaction = transaction;
        this.clock = clock;
    }

    /** Ejecuta los pasos y devuelve la vista con el certificado; ante una falla del aprovisionamiento queda {@code failed}. */
    Map<String, Object> start(String name, String hardwareId, String csrPem, UUID spaceId) {
        UUID onboardingId = UUID.randomUUID();
        UUID nodeId = transaction.execute(s -> {
            UUID id = nodes.insert(hardwareId == null || hardwareId.isBlank() ? "spazia-node" : hardwareId, true, false, name);
            jdbc.sql("INSERT INTO node_onboarding (node_onboarding_id, node_id, started_at) VALUES (?, ?, ?)").param(onboardingId)
                    .param(id).param(utc(clock.instant())).update();
            return id;
        });
        // Cada paso se registra antes de intentarlo: si falla, el alta queda failed en ese paso (sin saltos, C3).
        step(onboardingId, "certificate");
        NodeProvisioner.Issued issued;
        try {
            issued = provisioner.issue(nodeId, csrPem);
        } catch (RuntimeException e) {
            LOG.warn("Alta {} fallida al emitir el certificado", onboardingId, e);
            fail(onboardingId, "certificate_failed");
            return view(onboardingId).orElseThrow();
        }
        jdbc.sql("UPDATE node_onboarding SET certificate_id = ?, step = 'policy' WHERE node_onboarding_id = ?")
                .param(issued.certificateId()).param(onboardingId).update();
        try {
            provisioner.attachPolicy(nodeId, issued.certificateId());
        } catch (RuntimeException e) {
            LOG.warn("Alta {} fallida al vincular la política", onboardingId, e);
            fail(onboardingId, "policy_failed");
            return view(onboardingId).orElseThrow();
        }
        register(nodeId, issued);
        transaction.executeWithoutResult(s -> {
            step(onboardingId, "assignment");
            if (spaceId != null) {
                nodes.assign(nodeId, spaceId);
            }
            step(onboardingId, "first_publish");
        });
        Map<String, Object> out = new LinkedHashMap<>(view(onboardingId).orElseThrow());
        out.put("certificate_pem", issued.certificatePem());
        return out;
    }

    /** Anota el certificado del alta con su vigencia (SPEC-027 §2.3); si no se puede leer, lo completa la tarea de vencimientos. */
    private void register(UUID nodeId, NodeProvisioner.Issued issued) {
        NodeProvisioner.Rotated cert;
        try {
            cert = provisioner.describe(issued);
        } catch (IllegalStateException e) {
            LOG.warn("Certificado del nodo {} sin vigencia legible", nodeId, e);
            return;
        }
        transaction.executeWithoutResult(s -> {
            jdbc.sql("""
                    INSERT INTO node_certificate (certificate_id, node_id, status, not_before, not_after, created_at, activated_at)
                    VALUES (:id, :node, 'active', :from, :to, :now, :now) ON CONFLICT DO NOTHING
                    """).param("id", cert.certificateId()).param("node", nodeId).param("from", utc(cert.notBefore()))
                    .param("to", utc(cert.notAfter())).param("now", utc(clock.instant())).update();
            jdbc.sql("UPDATE node SET cert_not_after = ? WHERE node_id = ?").params(utc(cert.notAfter()), nodeId).update();
        });
    }

    Optional<Map<String, Object>> view(UUID onboardingId) {
        return jdbc.sql(SELECT + " WHERE o.node_onboarding_id = ?").param(onboardingId).query((rs, i) -> row(rs)).optional();
    }

    /** Página por {@code (started_at, id)} descendente. */
    List<Map<String, Object>> list(Cursor before, int limit) {
        String where = before == null ? "" : " WHERE (o.started_at, o.node_onboarding_id) < (?, ?)";
        var spec = jdbc.sql(SELECT + where + " ORDER BY o.started_at DESC, o.node_onboarding_id DESC LIMIT " + limit);
        var bound = before == null ? spec : spec.param(utc(before.ts())).param(before.id());
        return bound.query((rs, i) -> row(rs)).list();
    }

    /** Barrido: las altas sin primera publicación a los 15 minutos quedan fallidas; devuelve cuántas. */
    int expireStale() {
        return jdbc.sql("""
                UPDATE node_onboarding SET status = 'failed', error_code = 'first_publish_timeout', finished_at = ?
                WHERE status = 'in_progress' AND step = 'first_publish' AND started_at < ?
                """).param(utc(clock.instant())).param(utc(clock.instant().minus(FIRST_PUBLISH_LIMIT))).update();
    }

    private void step(UUID onboardingId, String step) {
        jdbc.sql("UPDATE node_onboarding SET step = ? WHERE node_onboarding_id = ?").param(step).param(onboardingId).update();
    }

    private void fail(UUID onboardingId, String code) {
        jdbc.sql("UPDATE node_onboarding SET status = 'failed', error_code = ?, finished_at = ? WHERE node_onboarding_id = ?")
                .param(code).param(utc(clock.instant())).param(onboardingId).update();
    }

    private static Map<String, Object> row(java.sql.ResultSet rs) throws java.sql.SQLException {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("node_onboarding_id", rs.getObject(1, UUID.class));
        v.put("node_id", rs.getObject(2, UUID.class));
        v.put("space_id", rs.getObject(3, UUID.class));
        v.put("status", rs.getString(4));
        v.put("step", rs.getString(5));
        v.put("certificate_pem", null);
        v.put("error_code", rs.getString(6));
        v.put("started_at", rs.getObject(7, OffsetDateTime.class).toInstant().toString());
        v.put("first_published_at", instant(rs.getObject(8, OffsetDateTime.class)));
        v.put("finished_at", instant(rs.getObject(9, OffsetDateTime.class)));
        return v;
    }

    private static String instant(OffsetDateTime t) {
        return t == null ? null : t.toInstant().toString();
    }

    private static OffsetDateTime utc(Instant i) {
        return OffsetDateTime.ofInstant(i, ZoneOffset.UTC);
    }
}
