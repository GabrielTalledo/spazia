package pe.edu.pucp.tesis.spazia.identity.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.http.ResponseEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.identity.internal.privacy.PrivacyService;
import pe.edu.pucp.tesis.spazia.shared.LiveStreams;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Perfil propio, baja de la cuenta (ARCO) y preferencias de apariencia (FE-107, FE-95, DLT-021, RF-09). Solo actúa sobre la persona de
 * la sesión: ningún identificador de otra persona llega por la ruta (INV-05).
 */
@RestController
class MeController {

    private final IdentityAccess access;
    private final ProfileService profiles;
    private final ProblemFactory problems;
    private final JdbcClient jdbc;
    private final TransactionTemplate tx;
    private final SessionService sessions;
    private final LiveStreams streams;
    private final AuditTrail audit;
    private final PreferenceSchema schema;
    private final PrivacyService privacy;
    private final JsonMapper mapper;
    private final Clock clock;

    MeController(IdentityAccess access, ProfileService profiles, ProblemFactory problems, JdbcClient jdbc, TransactionTemplate tx,
                 SessionService sessions, LiveStreams streams, AuditTrail audit, PreferenceSchema schema, PrivacyService privacy, JsonMapper mapper, Clock clock) {
        this.access = access;
        this.profiles = profiles;
        this.problems = problems;
        this.jdbc = jdbc;
        this.tx = tx;
        this.sessions = sessions;
        this.streams = streams;
        this.audit = audit;
        this.schema = schema;
        this.privacy = privacy;
        this.mapper = mapper;
        this.clock = clock;
    }

    @GetMapping("/api/v1/me")
    ResponseEntity<?> getMe(HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.requireSession(request);
        if (denied.isPresent()) {
            return denied.get();
        }
        return profiles.me(access.actor().orElseThrow().userId()).<ResponseEntity<?>>map(ResponseEntity::ok)
                .orElseGet(() -> problems.response(request, 401, null));
    }

    /** Rectificación ARCO: corrige el nombre visible de la propia cuenta; el correo y el rol no cambian aquí. Se audita sin guardar los valores. */
    @PatchMapping("/api/v1/me")
    ResponseEntity<?> rectifyMe(@RequestBody JsonNode body, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.requireRole(request, "user", "operator", "admin");
        if (denied.isPresent()) {
            return denied.get();
        }
        String name = body.isObject() && body.size() == 1 && body.path("display_name").isString() ? body.path("display_name").asString().strip() : null;
        if (name == null || name.isEmpty() || name.length() > 80 || name.codePoints().anyMatch(Character::isISOControl)) {
            return problems.response(request, 400, List.of(new FieldIssue("display_name", "Debe ser un texto de 1 a 80 caracteres, sin saltos de línea.")));
        }
        UUID id = access.actor().orElseThrow().userId();
        tx.executeWithoutResult(s -> {
            jdbc.sql("UPDATE app_user SET display_name = ? WHERE app_user_id = ?").param(name).param(id).update();
            audit.user("identity.profile.rectified", "app_user", id, null, id, Map.of("fields", List.of("display_name")));
        });
        return profiles.me(id).<ResponseEntity<?>>map(ResponseEntity::ok).orElseGet(() -> problems.response(request, 401, null));
    }

    /** Baja ARCO: borra sus datos personales según 03 §8, anonimiza la cuenta, verifica que no quede nada y cierra sus flujos en vivo (RNF-13, CP-29). */
    @DeleteMapping("/api/v1/me")
    ResponseEntity<?> deleteMyAccount(HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.requireRole(request, "user", "operator", "admin");
        if (denied.isPresent()) {
            return denied.get();
        }
        UUID id = access.actor().orElseThrow().userId();
        Integer status = tx.execute(s -> {
            if ("admin".equals(access.actor().get().role()) && jdbc.sql(
                    "SELECT count(*) FROM app_user WHERE role = 'admin' AND status = 'active'").query(Integer.class).single() <= 1) {
                return 409;
            }
            Map<String, Integer> deleted = privacy.eraseAndVerify(id);
            audit.user("identity.account.anonymized", "app_user", id, null, id, Map.of("verified", true, "deleted", deleted));
            return 204;
        });
        if (status != null && status == 409) {
            return problems.response(request, 409, "last_admin", null);
        }
        streams.closeUser(id);
        return ResponseEntity.noContent().header(HttpHeaders.SET_COOKIE, IdentityAccess.sessionCookie("", 0).toString()).build();
    }

    @GetMapping("/api/v1/me/preferences")
    ResponseEntity<?> getMyPreferences(HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.requireRole(request, "user", "operator", "admin");
        if (denied.isPresent()) {
            return denied.get();
        }
        return ResponseEntity.ok(load(access.actor().orElseThrow().userId()));
    }

    @PutMapping("/api/v1/me/preferences")
    ResponseEntity<?> setMyPreferences(@RequestBody JsonNode body, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.requireRole(request, "user", "operator", "admin");
        if (denied.isPresent()) {
            return denied.get();
        }
        List<FieldIssue> issues = body.isObject() && body.size() == 2 && body.has("values") && body.path("expected_version").canConvertToInt()
                && body.path("expected_version").asInt() >= 0 ? schema.validate(body.path("values"))
                : List.of(new FieldIssue("expected_version", "Debe enviarse values y expected_version (entero ≥ 0)."));
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        UUID id = access.actor().orElseThrow().userId();
        int expected = body.path("expected_version").asInt();
        String json = mapper.writeValueAsString(body.path("values"));
        OffsetDateTime now = OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC);
        boolean saved;
        if (expected == 0) {
            try {
                saved = jdbc.sql("INSERT INTO user_preference (app_user_id, prefs, version, updated_at) VALUES (?, CAST(? AS jsonb), 1, ?)")
                        .param(id).param(json).param(now).update() == 1;
            } catch (DuplicateKeyException e) {
                saved = false;
            }
        } else {
            saved = jdbc.sql("""
                    UPDATE user_preference SET prefs = CAST(:p AS jsonb), version = version + 1, updated_at = :now
                    WHERE app_user_id = :u AND version = :v
                    """).param("p", json).param("now", now).param("u", id).param("v", expected).update() == 1;
        }
        return saved ? ResponseEntity.ok(load(id)) : problems.response(request, 409, "version_conflict", null);
    }

    private Map<String, Object> load(UUID userId) {
        Map<String, Object> out = new LinkedHashMap<>();
        Optional<Map<String, Object>> row = jdbc.sql("SELECT prefs::text, version, updated_at FROM user_preference WHERE app_user_id = ?")
                .param(userId).query((rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("values", mapper.readTree(rs.getString(1)));
                    m.put("version", rs.getInt(2));
                    m.put("stored", true);
                    m.put("updated_at", rs.getObject(3, OffsetDateTime.class));
                    return m;
                }).optional();
        if (row.isPresent()) {
            return row.get();
        }
        out.put("values", schema.defaults());
        out.put("version", 0);
        out.put("stored", false);
        out.put("updated_at", null);
        return out;
    }
}
