package pe.edu.pucp.tesis.spazia.identity.internal;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;

/**
 * Decide qué hace el ingreso con las afirmaciones ya verificadas del proveedor (SPEC-003 R6, R7, R12; DLT-027): ancla la identidad en
 * (emisor, sub) sin fusionar por correo, siembra al primer administrador cuando no hay ninguno, aprueba por dominio o correo
 * permitidos y, si no cumple, rechaza o deja pendiente según la configuración. Todo ocurre en una transacción.
 */
@Component
class LoginService {

    /** Resultado del ingreso: {@code token} solo existe si {@code kind} es {@code SESSION}. */
    record Outcome(Kind kind, String token, boolean totpRequired) {
        enum Kind { SESSION, PENDING, REJECTED }
    }

    static final String PREASSIGNED_ISSUER = "urn:spazia:preassigned";
    private static final String[] PALETTE = {"#0F766E", "#1D4ED8", "#7C3AED", "#B45309", "#BE123C", "#4D7C0F", "#0E7490", "#A21CAF"};
    private static final long SEED_LOCK = 7_001_001L;

    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final SessionService sessions;
    private final AuditTrail audit;
    private final IdentityProperties props;
    private final Clock clock;

    LoginService(JdbcClient jdbc, TransactionTemplate tx, SessionService sessions, AuditTrail audit, IdentityProperties props, Clock clock) {
        this.jdbc = jdbc;
        this.tx = tx;
        this.sessions = sessions;
        this.audit = audit;
        this.props = props;
        this.clock = clock;
    }

    Outcome complete(IdentityProvider.Claims c, String ipTrunc, String userAgent) {
        if (!c.emailVerified()) {
            throw new IdentityProvider.LoginException("Correo no verificado");
        }
        return tx.execute(s -> decide(c, ipTrunc, userAgent));
    }

    private Outcome decide(IdentityProvider.Claims c, String ip, String ua) {
        OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        record Found(UUID id, String role, String status) {
        }
        Optional<Found> found = jdbc.sql("SELECT app_user_id, role, status FROM app_user WHERE issuer = :i AND subject = :s")
                .param("i", c.issuer()).param("s", c.subject())
                .query((rs, i) -> new Found(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3))).optional();
        if (found.isEmpty()) {
            jdbc.sql("SELECT pg_advisory_xact_lock(?)").param(SEED_LOCK).query().singleRow();
            // Alta por un administrador: se liga a la primera identidad verificada con ese correo (acto del administrador, no fusión).
            found = jdbc.sql("""
                    UPDATE app_user SET issuer = :i, subject = :s, updated_at = :now
                    WHERE issuer = :pre AND email = :e AND status = 'active' RETURNING app_user_id, role, status
                    """).param("i", c.issuer()).param("s", c.subject()).param("now", now).param("pre", PREASSIGNED_ISSUER)
                    .param("e", c.email()).query((rs, i) -> new Found(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3)))
                    .optional();
            if (found.isEmpty()) {
                Optional<Outcome> created = createAccount(c, ip, ua);
                if (created.isPresent()) {
                    return created.get();
                }
                found = jdbc.sql("SELECT app_user_id, role, status FROM app_user WHERE issuer = :i AND subject = :s")
                        .param("i", c.issuer()).param("s", c.subject())
                        .query((rs, i) -> new Found(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3))).optional();
            }
        }
        Found user = found.orElseThrow();
        if (!"active".equals(user.status())) {
            return new Outcome(Outcome.Kind.PENDING, null, false);
        }
        jdbc.sql("UPDATE app_user SET last_login_at = :now, email = :e WHERE app_user_id = :u")
                .param("now", now).param("e", c.email()).param("u", user.id()).update();
        return session(user.id(), user.role(), ip, ua);
    }

    /** Crea la cuenta de una identidad nueva, o devuelve vacío para reintentar la lectura tras la carrera del administrador semilla. */
    private Optional<Outcome> createAccount(IdentityProvider.Claims c, String ip, String ua) {
        boolean noAdmin = jdbc.sql("SELECT NOT EXISTS (SELECT 1 FROM app_user WHERE role = 'admin' AND status = 'active')")
                .query(Boolean.class).single();
        String seed = props.seedAdminEmail() == null ? "" : props.seedAdminEmail().trim().toLowerCase(Locale.ROOT);
        if (noAdmin && !seed.isEmpty() && seed.equals(c.email())) {
            UUID id = insertUser(c, "admin", "active");
            seedLists(id);
            audit.system("identity.admin.seeded", "app_user", id, null, Map.of("reason", "no_active_admin"));
            return Optional.of(session(id, "admin", ip, ua));
        }
        if (allowed(c)) {
            UUID id = insertUser(c, "user", "active");
            audit.system("identity.user.created", "app_user", id, null, Map.of("approval", "allowed_list"));
            return Optional.of(session(id, "user", ip, ua));
        }
        if ("pending".equalsIgnoreCase(props.pendingMode())) {
            UUID id = insertUser(c, "user", "pending");
            audit.system("identity.user.pending", "app_user", id, null, Map.of());
            return Optional.of(new Outcome(Outcome.Kind.PENDING, null, false));
        }
        return Optional.of(new Outcome(Outcome.Kind.REJECTED, null, false));
    }

    /** Dominio efectivo: {@code hd} del token; una cuenta personal de Google sin {@code hd} solo cuenta como gmail.com (DLT-027). */
    private boolean allowed(IdentityProvider.Claims c) {
        String domain = c.hostedDomain() != null ? c.hostedDomain() : c.email().endsWith("@gmail.com") ? "gmail.com" : null;
        boolean byDomain = domain != null
                && jdbc.sql("SELECT EXISTS (SELECT 1 FROM allowed_domain WHERE domain = ?)").param(domain).query(Boolean.class).single();
        return byDomain || jdbc.sql("SELECT EXISTS (SELECT 1 FROM allowed_email WHERE email = ?)").param(c.email()).query(Boolean.class).single();
    }

    private UUID insertUser(IdentityProvider.Claims c, String role, String status) {
        UUID id = UUID.randomUUID();
        String name = c.name() == null || c.name().isBlank() ? c.email().substring(0, c.email().indexOf('@')) : c.name();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status, last_login_at)
                VALUES (:id, :i, :s, :e, :n, :color, :role, :status, now())
                """).param("id", id).param("i", c.issuer()).param("s", c.subject()).param("e", c.email()).param("n", name)
                .param("color", PALETTE[Math.floorMod(c.subject().hashCode(), PALETTE.length)]).param("role", role).param("status", status)
                .update();
        return id;
    }

    /** Siembra de listas (DLT-027): los dominios y correos de la configuración quedan como datos editables por el administrador. */
    private void seedLists(UUID admin) {
        List<String> domains = props.seedDomains() == null ? List.of() : props.seedDomains();
        for (String d : domains) {
            jdbc.sql("INSERT INTO allowed_domain (domain, created_by) VALUES (?, ?) ON CONFLICT DO NOTHING")
                    .param(d.trim().toLowerCase(Locale.ROOT)).param(admin).update();
        }
        List<String> emails = props.seedEmails() == null ? List.of() : props.seedEmails();
        for (String e : emails) {
            jdbc.sql("""
                    INSERT INTO allowed_email (allowed_email_id, email, note, created_by) VALUES (gen_random_uuid(), ?, 'Semilla', ?)
                    ON CONFLICT DO NOTHING
                    """).param(e.trim().toLowerCase(Locale.ROOT)).param(admin).update();
        }
    }

    private Outcome session(UUID userId, String role, String ip, String ua) {
        boolean admin = "admin".equals(role);
        String token = sessions.create(userId, role, admin, false, ip, ua);
        return new Outcome(Outcome.Kind.SESSION, token, admin);
    }
}
