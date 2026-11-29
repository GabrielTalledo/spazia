package pe.edu.pucp.tesis.spazia.devices.internal.certs;

import jakarta.servlet.http.HttpServletRequest;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.devices.internal.fleet.FleetEndpoint;
import pe.edu.pucp.tesis.spazia.devices.internal.fleet.FleetError;
import pe.edu.pucp.tesis.spazia.shared.Actor;

/**
 * Vigencias y rotación de certificados (FE-54, SPEC-027 R4 a R7): solo {@code admin}; pedir una rotación exige TOTP reciente. Las
 * respuestas llevan metadatos públicos y nunca material de clave.
 */
@RestController
class CertificateController extends FleetEndpoint {

    private static final int DEFAULT_LIMIT = 50;
    private static final int MAX_LIMIT = 100;

    private final CertificateStore store;
    private final RotationService rotations;
    private final JdbcClient jdbc;
    private final Clock clock;

    CertificateController(CertificateStore store, RotationService rotations, JdbcClient jdbc, Clock clock) {
        this.store = store;
        this.rotations = rotations;
        this.jdbc = jdbc;
        this.clock = clock;
    }

    private record Position(Instant at, String id) {
    }

    @GetMapping("/api/v1/nodes/{node_id}/certificate")
    Map<String, Object> current(@PathVariable("node_id") UUID nodeId) {
        require(ADMIN);
        return view(store.active(nodeId).orElseThrow(FleetError::notFound));
    }

    @GetMapping("/api/v1/nodes/{node_id}/certificates")
    Map<String, Object> history(@PathVariable("node_id") UUID nodeId, @RequestParam(required = false) String cursor,
                                @RequestParam(required = false) Integer limit) {
        require(ADMIN);
        requireNode(nodeId);
        int size = size(limit);
        Position after = decode(cursor);
        List<CertificateStore.Certificate> rows = store.history(nodeId, after.at(), after.id(), size + 1);
        return page(rows, size, CertificateStore.Certificate::createdAt);
    }

    @GetMapping("/api/v1/fleet/certificates")
    Map<String, Object> expiring(@RequestParam(name = "expiring_within_days", defaultValue = "30") int days,
                                 @RequestParam(required = false) String cursor, @RequestParam(required = false) Integer limit) {
        require(ADMIN);
        if (days < 1 || days > 365) {
            throw FleetError.invalid("expiring_within_days", "Debe estar entre 1 y 365.");
        }
        int size = size(limit);
        Position after = decode(cursor);
        List<CertificateStore.Certificate> rows =
                store.expiring(clock.instant().plus(Duration.ofDays(days)), after.at(), after.id(), size + 1);
        return page(rows, size, CertificateStore.Certificate::notAfter);
    }

    @PostMapping("/api/v1/nodes/{node_id}/certificate/rotate")
    ResponseEntity<Map<String, Object>> rotate(@PathVariable("node_id") UUID nodeId, HttpServletRequest request) {
        Actor actor = require(ADMIN);
        requireTotp(request);
        limitWrites(actor);
        return ResponseEntity.status(202).body(view(rotations.request(nodeId, actor.userId())));
    }

    @GetMapping("/api/v1/nodes/{node_id}/certificate-rotations/{rotation_id}")
    Map<String, Object> rotation(@PathVariable("node_id") UUID nodeId, @PathVariable("rotation_id") UUID rotationId) {
        require(ADMIN);
        return view(store.rotation(rotationId, nodeId).orElseThrow(FleetError::notFound));
    }

    private void requireNode(UUID nodeId) {
        if (!jdbc.sql("SELECT EXISTS (SELECT 1 FROM node WHERE node_id = ?)").param(nodeId).query(Boolean.class).single()) {
            throw FleetError.notFound();
        }
    }

    private Map<String, Object> page(List<CertificateStore.Certificate> rows, int size,
                                     java.util.function.Function<CertificateStore.Certificate, Instant> key) {
        List<CertificateStore.Certificate> shown = rows.size() > size ? rows.subList(0, size) : rows;
        String next = null;
        if (rows.size() > size) {
            CertificateStore.Certificate last = shown.get(shown.size() - 1);
            String raw = key.apply(last) + "|" + last.certificateId();
            next = Base64.getUrlEncoder().withoutPadding().encodeToString(raw.getBytes(StandardCharsets.UTF_8));
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", shown.stream().map(this::view).toList());
        out.put("next_cursor", next);
        return out;
    }

    private static int size(Integer limit) {
        if (limit != null && (limit < 1 || limit > MAX_LIMIT)) {
            throw FleetError.invalid("limit", "Debe estar entre 1 y " + MAX_LIMIT + ".");
        }
        return limit == null ? DEFAULT_LIMIT : limit;
    }

    private static Position decode(String cursor) {
        if (cursor == null || cursor.isBlank()) {
            return new Position(null, null);
        }
        try {
            String raw = new String(Base64.getUrlDecoder().decode(cursor), StandardCharsets.UTF_8);
            int bar = raw.indexOf('|');
            return new Position(Instant.parse(raw.substring(0, bar)), raw.substring(bar + 1));
        } catch (RuntimeException e) {
            throw FleetError.invalid("cursor", "El cursor no es válido.");
        }
    }

    private Map<String, Object> view(CertificateStore.Certificate c) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("certificate_id", c.certificateId());
        v.put("node_id", c.nodeId());
        v.put("status", c.status());
        v.put("not_before", c.notBefore().toString());
        v.put("not_after", c.notAfter().toString());
        // Días completos que faltan; negativo si ya venció.
        v.put("days_left", Math.floorDiv(Duration.between(clock.instant(), c.notAfter()).toSeconds(), 86400L));
        v.put("activated_at", text(c.activatedAt()));
        v.put("revoked_at", text(c.revokedAt()));
        v.put("revoke_reason", c.revokeReason());
        return v;
    }

    private static Map<String, Object> view(CertificateStore.Rotation r) {
        Map<String, Object> v = new LinkedHashMap<>();
        v.put("rotation_id", r.rotationId());
        v.put("node_id", r.nodeId());
        v.put("trigger", r.trigger());
        v.put("status", r.status());
        v.put("old_certificate_id", r.oldCertificateId());
        v.put("new_certificate_id", r.newCertificateId());
        v.put("failure_code", r.failureCode());
        v.put("created_at", r.createdAt().toString());
        v.put("finished_at", text(r.finishedAt()));
        return v;
    }

    private static String text(Instant instant) {
        return instant == null ? null : instant.toString();
    }
}
