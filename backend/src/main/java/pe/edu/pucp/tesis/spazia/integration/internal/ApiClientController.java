package pe.edu.pucp.tesis.spazia.integration.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.shared.AuditRequested;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;

/**
 * Administración de clientes de la API pública (SPEC-022 R1, R2, R9; D-44): la clave se muestra una sola vez al crearla, se guarda
 * solo su hash y la revocación es inmediata. Alta y revocación exigen segundo factor reciente y quedan en la auditoría sin la clave.
 */
@RestController
@RequestMapping("/api/v1/api-clients")
class ApiClientController {

    private static final Set<String> SCOPES = Set.of("space:read", "aggregates:read");

    private final ApiClientStore store;
    private final AdminAccess access;
    private final ProblemFactory problems;
    private final ApplicationEventPublisher events;
    private final IntegrationSettings settings;
    private final Clock clock;

    ApiClientController(ApiClientStore store, AdminAccess access, ProblemFactory problems, ApplicationEventPublisher events,
                        IntegrationSettings settings, Clock clock) {
        this.store = store;
        this.access = access;
        this.problems = problems;
        this.events = events;
        this.settings = settings;
        this.clock = clock;
    }

    @GetMapping
    ResponseEntity<?> list(Authentication auth, HttpServletRequest req) {
        if (!access.isAdmin(auth)) {
            return problems.response(req, 403, null);
        }
        return ResponseEntity.ok(store.list().stream().map(ApiClientStore::view).toList());
    }

    @PostMapping
    ResponseEntity<?> create(@RequestBody Map<String, Object> body, Authentication auth, HttpServletRequest req) {
        if (!access.isAdmin(auth)) {
            return problems.response(req, 403, null);
        }
        if (!access.totpRecent(req)) {
            return problems.response(req, 403, "totp_required", null);
        }
        List<FieldIssue> issues = new ArrayList<>();
        String name = body.get("name") instanceof String s ? s.strip() : null;
        if (name == null || name.isEmpty() || name.length() > 80) {
            issues.add(new FieldIssue("name", "Escribe un nombre de 1 a 80 caracteres."));
        }
        Set<String> scopes = strings(body.get("scopes"));
        if (scopes == null || scopes.isEmpty() || !SCOPES.containsAll(scopes)) {
            issues.add(new FieldIssue("scopes", "Elige al menos un permiso válido."));
        }
        Object rawQuota = body.getOrDefault("quota_per_minute", settings.defaultQuota());
        int quota = rawQuota instanceof Integer q ? q : -1;
        if (quota < 1 || quota > 600) {
            issues.add(new FieldIssue("quota_per_minute", "La cuota debe estar entre 1 y 600 consultas por minuto."));
        }
        List<UUID> spaces = spaceIds(body.get("space_ids"));
        if (spaces == null || spaces.isEmpty() || spaces.size() > 50 || !store.assignable(spaces).containsAll(spaces)) {
            issues.add(new FieldIssue("space_ids", "Elige de 1 a 50 espacios existentes y no archivados."));
        }
        if (!issues.isEmpty()) {
            return problems.response(req, 400, issues);
        }
        if (store.nameTaken(name)) {
            return problems.response(req, 409, List.of(new FieldIssue("name", "Ya existe un cliente con ese nombre.")));
        }
        UUID id = UUID.randomUUID();
        ApiKeys.Issued key = ApiKeys.issue();
        store.insert(id, name, AdminAccess.actorId(auth), key, scopes, quota, spaces);
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("name", name);
        detail.put("key_prefix", key.prefix());
        detail.put("scopes", scopes.stream().sorted().toList());
        detail.put("quota_per_minute", quota);
        detail.put("space_ids", spaces.stream().map(UUID::toString).toList());
        events.publishEvent(new AuditRequested("api_client.created", "api_client", id, null, AdminAccess.actorId(auth), detail));
        Map<String, Object> view = new LinkedHashMap<>(ApiClientStore.view(store.find(id).orElseThrow()));
        view.put("api_key", key.key());
        return ResponseEntity.status(201).body(view);
    }

    @PostMapping("/{id}/revoke")
    ResponseEntity<?> revoke(@PathVariable("id") String rawId, Authentication auth, HttpServletRequest req) {
        if (!access.isAdmin(auth)) {
            return problems.response(req, 403, null);
        }
        if (!access.totpRecent(req)) {
            return problems.response(req, 403, "totp_required", null);
        }
        Optional<ApiClientStore.Row> row = parse(rawId).flatMap(store::find);
        if (row.isEmpty()) {
            return problems.response(req, 404, null);
        }
        if (!store.revoke(row.get().id(), clock.instant())) {
            return problems.response(req, 409, null);
        }
        events.publishEvent(new AuditRequested("api_client.revoked", "api_client", row.get().id(), null,
                AdminAccess.actorId(auth), Map.of("key_prefix", row.get().prefix())));
        return ResponseEntity.ok(ApiClientStore.view(store.find(row.get().id()).orElseThrow()));
    }

    @GetMapping("/{id}/usage")
    ResponseEntity<?> usage(@PathVariable("id") String rawId, @RequestParam(name = "from", required = false) String rawFrom,
                            @RequestParam(name = "to", required = false) String rawTo, Authentication auth,
                            HttpServletRequest req) {
        if (!access.isAdmin(auth)) {
            return problems.response(req, 403, null);
        }
        Optional<ApiClientStore.Row> row = parse(rawId).flatMap(store::find);
        if (row.isEmpty()) {
            return problems.response(req, 404, null);
        }
        Instant to;
        Instant from;
        try {
            to = rawTo == null ? clock.instant() : Instant.parse(rawTo);
            from = rawFrom == null ? to.minus(Duration.ofHours(24)) : Instant.parse(rawFrom);
        } catch (DateTimeParseException e) {
            return problems.response(req, 400, List.of(new FieldIssue("from", "Usa fechas en formato ISO 8601.")));
        }
        if (!from.isBefore(to) || Duration.between(from, to).compareTo(Duration.ofDays(7)) > 0) {
            return problems.response(req, 400, List.of(new FieldIssue("from", "El rango debe ser positivo y de hasta 7 días.")));
        }
        List<Map<String, Object>> buckets = store.usage(row.get().id(), from, to).stream()
                .map(b -> Map.<String, Object>of("hour", b.hour().toString(), "requests", b.requests(), "throttled", b.throttled()))
                .toList();
        return ResponseEntity.ok(Map.of("api_client_id", row.get().id().toString(), "from", from.toString(), "to", to.toString(),
                "buckets", buckets));
    }

    private static Optional<UUID> parse(String raw) {
        try {
            return Optional.of(UUID.fromString(raw));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    private static Set<String> strings(Object raw) {
        if (!(raw instanceof List<?> list)) {
            return null;
        }
        Set<String> out = new LinkedHashSet<>();
        for (Object o : list) {
            if (!(o instanceof String s) || !out.add(s)) {
                return null;
            }
        }
        return out;
    }

    private static List<UUID> spaceIds(Object raw) {
        Set<String> ids = strings(raw);
        if (ids == null) {
            return null;
        }
        List<UUID> out = new ArrayList<>();
        for (String s : ids) {
            Optional<UUID> id = parse(s);
            if (id.isEmpty()) {
                return null;
            }
            out.add(id.get());
        }
        return out;
    }
}
