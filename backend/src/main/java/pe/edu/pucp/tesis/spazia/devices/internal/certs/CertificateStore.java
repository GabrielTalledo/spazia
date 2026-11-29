package pe.edu.pucp.tesis.spazia.devices.internal.certs;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Registro de certificados del nodo y de sus rotaciones (FE-54, SPEC-027 §2.3, ADR-0028): solo metadatos públicos, nunca material de
 * clave. Los cambios de estado se escriben dentro de la transacción de quien llama.
 */
@Component
class CertificateStore {

    private static final String CERTIFICATE = """
            SELECT c.certificate_id, c.node_id, c.status, c.not_before, c.not_after, c.created_at, c.activated_at, c.revoked_at,
                   c.revoke_reason FROM node_certificate c
            """;
    private static final String ROTATION = """
            SELECT rotation_id, node_id, old_certificate_id, new_certificate_id, job_id, trigger, status, failure_code, created_at,
                   finished_at FROM certificate_rotation
            """;

    record Certificate(String certificateId, UUID nodeId, String status, Instant notBefore, Instant notAfter, Instant createdAt,
                       Instant activatedAt, Instant revokedAt, String revokeReason) {
    }

    record Rotation(UUID rotationId, UUID nodeId, String oldCertificateId, String newCertificateId, String jobId, String trigger,
                    String status, String failureCode, Instant createdAt, Instant finishedAt) {

        boolean open() {
            return finishedAt == null;
        }
    }

    private final JdbcClient jdbc;

    CertificateStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Certificate> find(String certificateId) {
        return jdbc.sql(CERTIFICATE + " WHERE c.certificate_id = ?").param(certificateId).query((rs, n) -> certificate(rs)).optional();
    }

    Optional<Certificate> active(UUID nodeId) {
        return jdbc.sql(CERTIFICATE + " WHERE c.node_id = ? AND c.status = 'active'").param(nodeId)
                .query((rs, n) -> certificate(rs)).optional();
    }

    /** Certificados del nodo, del más reciente al más antiguo, a partir del último visto (instante e identificador). */
    List<Certificate> history(UUID nodeId, Instant afterAt, String afterId, int limit) {
        String more = afterAt == null ? "" : " AND (c.created_at, c.certificate_id) < (?, ?)";
        var query = jdbc.sql(CERTIFICATE + " WHERE c.node_id = ?" + more
                + " ORDER BY c.created_at DESC, c.certificate_id DESC LIMIT " + limit).param(nodeId);
        var bound = afterAt == null ? query : query.param(utc(afterAt)).param(afterId);
        return bound.query((rs, n) -> certificate(rs)).list();
    }

    /** Certificados activos de nodos vigentes que vencen hasta {@code until}, del más próximo al más lejano. */
    List<Certificate> expiring(Instant until, Instant afterAt, String afterId, int limit) {
        String more = afterAt == null ? "" : " AND (c.not_after, c.certificate_id) > (?, ?)";
        var query = jdbc.sql(CERTIFICATE + """
                 JOIN node n ON n.node_id = c.node_id AND n.status <> 'retired'
                WHERE c.status = 'active' AND c.not_after <= ?
                """ + more + " ORDER BY c.not_after, c.certificate_id LIMIT " + limit).param(utc(until));
        var bound = afterAt == null ? query : query.param(utc(afterAt)).param(afterId);
        return bound.query((rs, n) -> certificate(rs)).list();
    }

    /** Inserta un certificado activo si el nodo no tiene ninguno y el identificador es nuevo; devuelve si lo insertó. */
    boolean insertActive(String certificateId, UUID nodeId, Instant notBefore, Instant notAfter, Instant now) {
        return jdbc.sql("""
                INSERT INTO node_certificate (certificate_id, node_id, status, not_before, not_after, created_at, activated_at)
                SELECT :id, :node, 'active', :from, :to, :now, :now
                WHERE NOT EXISTS (SELECT 1 FROM node_certificate WHERE node_id = :node AND status = 'active')
                ON CONFLICT DO NOTHING
                """).param("id", certificateId).param("node", nodeId).param("from", utc(notBefore)).param("to", utc(notAfter))
                .param("now", utc(now)).update() == 1;
    }

    void insertPending(String certificateId, UUID nodeId, Instant notBefore, Instant notAfter, Instant now) {
        jdbc.sql("""
                INSERT INTO node_certificate (certificate_id, node_id, status, not_before, not_after, created_at)
                VALUES (?, ?, 'pending', ?, ?, ?)
                """).params(certificateId, nodeId, utc(notBefore), utc(notAfter), utc(now)).update();
    }

    void activate(String certificateId, Instant now) {
        jdbc.sql("UPDATE node_certificate SET status = 'active', activated_at = ? WHERE certificate_id = ?")
                .params(utc(now), certificateId).update();
    }

    void markRevoked(String certificateId, String reason, Instant now) {
        jdbc.sql("""
                UPDATE node_certificate SET status = 'revoked', revoked_at = ?, revoke_reason = ?
                WHERE certificate_id = ? AND status <> 'revoked'
                """).params(utc(now), reason, certificateId).update();
    }

    /**
     * Identificadores que aún pueden conectar al nodo: filas no revocadas y los emitidos por un alta que no tienen fila (certificado sin
     * vencimiento conocido). La baja los revoca todos (SPEC-027 R1).
     */
    List<String> usable(UUID nodeId) {
        return new ArrayList<>(jdbc.sql("""
                SELECT certificate_id FROM node_certificate WHERE node_id = :node AND status <> 'revoked'
                UNION
                SELECT o.certificate_id FROM node_onboarding o
                WHERE o.node_id = :node AND o.certificate_id IS NOT NULL
                  AND NOT EXISTS (SELECT 1 FROM node_certificate c WHERE c.certificate_id = o.certificate_id)
                ORDER BY 1
                """).param("node", nodeId).query(String.class).list());
    }

    Optional<Rotation> rotation(UUID rotationId, UUID nodeId) {
        return jdbc.sql(ROTATION + " WHERE rotation_id = ? AND node_id = ?").params(rotationId, nodeId)
                .query((rs, n) -> rotationRow(rs)).optional();
    }

    /** Igual que {@link #rotation}, con la fila bloqueada hasta el final de la transacción. */
    Optional<Rotation> lockRotation(UUID rotationId, UUID nodeId) {
        return jdbc.sql(ROTATION + " WHERE rotation_id = ? AND node_id = ? FOR UPDATE").params(rotationId, nodeId)
                .query((rs, n) -> rotationRow(rs)).optional();
    }

    List<Rotation> openRotations() {
        return jdbc.sql(ROTATION + " WHERE finished_at IS NULL ORDER BY created_at").query((rs, n) -> rotationRow(rs)).list();
    }

    Optional<Rotation> openRotation(UUID nodeId) {
        return jdbc.sql(ROTATION + " WHERE node_id = ? AND finished_at IS NULL").param(nodeId)
                .query((rs, n) -> rotationRow(rs)).optional();
    }

    void insertRotation(UUID rotationId, UUID nodeId, String oldId, String jobId, String trigger, UUID requestedBy, Instant now) {
        jdbc.sql("""
                INSERT INTO certificate_rotation
                    (rotation_id, node_id, old_certificate_id, job_id, trigger, status, requested_by, created_at)
                VALUES (:id, :node, :old, :job, :trigger, 'requested', :by, :at)
                """).param("id", rotationId).param("node", nodeId).param("old", oldId).param("job", jobId).param("trigger", trigger)
                .param("by", requestedBy, java.sql.Types.OTHER).param("at", utc(now)).update();
    }

    void issued(UUID rotationId, String newCertificateId) {
        jdbc.sql("UPDATE certificate_rotation SET status = 'issued', new_certificate_id = ? WHERE rotation_id = ?")
                .params(newCertificateId, rotationId).update();
    }

    /** Cierra la rotación en {@code succeeded}, {@code failed} (con código) o {@code expired}. */
    void finish(UUID rotationId, String status, String failureCode, Instant now) {
        jdbc.sql("""
                UPDATE certificate_rotation SET status = :status, failure_code = :code, finished_at = :at
                WHERE rotation_id = :id AND finished_at IS NULL
                """).param("status", status).param("code", failureCode, java.sql.Types.VARCHAR).param("at", utc(now))
                .param("id", rotationId).update();
    }

    private static Certificate certificate(ResultSet rs) throws SQLException {
        return new Certificate(rs.getString("certificate_id"), rs.getObject("node_id", UUID.class), rs.getString("status"),
                instant(rs, "not_before"), instant(rs, "not_after"), instant(rs, "created_at"), instant(rs, "activated_at"),
                instant(rs, "revoked_at"), rs.getString("revoke_reason"));
    }

    private static Rotation rotationRow(ResultSet rs) throws SQLException {
        return new Rotation(rs.getObject("rotation_id", UUID.class), rs.getObject("node_id", UUID.class),
                rs.getString("old_certificate_id"), rs.getString("new_certificate_id"), rs.getString("job_id"),
                rs.getString("trigger"), rs.getString("status"), rs.getString("failure_code"), instant(rs, "created_at"),
                instant(rs, "finished_at"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime value = rs.getObject(column, OffsetDateTime.class);
        return value == null ? null : value.toInstant();
    }

    private static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }
}
