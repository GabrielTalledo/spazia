package pe.edu.pucp.tesis.spazia.identity.internal;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;

/**
 * Orden operativa de sesiones de prueba (SD-11, ADR-0011): sin ruta HTTP, solo al arrancar con {@code spazia.identity.issue-test-sessions}.
 * Crea cuentas de prueba por rol (emisor propio) y una sesión de hasta 2 h por cada una; entrega los identificadores en archivos de
 * acceso restringido y nunca los imprime ni los registra. Cada emisión queda auditada.
 */
@Component
@ConditionalOnProperty(name = "spazia.identity.issue-test-sessions", havingValue = "true")
class TestSessionOrder implements ApplicationRunner {

    static final String ISSUER = "urn:spazia:test-account";
    private static final List<String> ROLES = List.of("user", "operator", "admin");

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final SessionService sessions;
    private final TotpService totp;
    private final AuditTrail audit;
    private final IdentityProperties props;

    TestSessionOrder(JdbcClient jdbc, TransactionTemplate tx, SessionService sessions, TotpService totp, AuditTrail audit,
                     IdentityProperties props) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.sessions = sessions;
        this.totp = totp;
        this.audit = audit;
        this.props = props;
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        issue(Path.of(props.testSessionsDir()));
    }

    /** Emite una sesión por rol y escribe {@code <rol>.json} en el directorio; devuelve los roles emitidos. */
    List<String> issue(Path dir) throws IOException {
        Files.createDirectories(dir);
        for (String role : ROLES) {
            Map<String, Object> out = tx.execute(s -> emit(role));
            Path file = dir.resolve(role + ".json");
            Files.writeString(file, new tools.jackson.databind.json.JsonMapper().writeValueAsString(out), StandardCharsets.UTF_8);
            try {
                Files.setPosixFilePermissions(file, PosixFilePermissions.fromString("rw-------"));
            } catch (UnsupportedOperationException e) {
                // Sistema de archivos sin permisos POSIX (Windows de desarrollo): el directorio queda fuera del repositorio.
            }
        }
        return ROLES;
    }

    /** Nombre que la interfaz muestra para la cuenta de cada rol. */
    static String displayName(String role) {
        return switch (role) {
            case "admin" -> "Administración";
            case "operator" -> "Operación";
            default -> "Visitante";
        };
    }

    private Map<String, Object> emit(String role) {
        String subject = "test-" + role;
        String email = subject + "@test.spazia.invalid";
        UUID id = jdbc.sql("SELECT app_user_id FROM app_user WHERE issuer = ? AND subject = ?").param(ISSUER).param(subject)
                .query(UUID.class).optional().orElseGet(() -> {
                    UUID created = UUID.randomUUID();
                    jdbc.sql("""
                            INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status, is_test_account)
                            VALUES (:id, :iss, :sub, :email, :name, '#64748B', :role, 'active', true)
                            """).param("id", created).param("iss", ISSUER).param("sub", subject).param("email", email)
                            .param("name", displayName(role)).param("role", role).update();
                    return created;
                });
        // Nombre visible para personas (constitución 10): sin rótulos internos; corrige también cuentas ya creadas.
        jdbc.sql("UPDATE app_user SET display_name = ? WHERE app_user_id = ? AND display_name <> ?")
                .param(displayName(role)).param(id).param(displayName(role)).update();
        String token = sessions.create(id, role, false, true, "0.0.0.0", "orden-operativa");
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("role", role);
        out.put("user_id", id);
        out.put("session", token);
        out.put("csrf", IdentityAccess.csrfValue(token));
        if ("admin".equals(role)) {
            jdbc.sql("UPDATE user_session SET mfa_verified = true, mfa_verified_at = now() WHERE token_hash = ?")
                    .param(SessionDirectory.sha256(token)).update();
            totp.startEnrollment(id, email).ifPresent(uri -> out.put("otpauth_uri", uri));
        }
        out.put("expires_at", jdbc.sql("SELECT absolute_expires_at FROM user_session WHERE token_hash = ?")
                .param(SessionDirectory.sha256(token)).query(OffsetDateTime.class).single());
        audit.system("identity.test_session.issued", "app_user", id, null, Map.of("role", role));
        return out;
    }
}
