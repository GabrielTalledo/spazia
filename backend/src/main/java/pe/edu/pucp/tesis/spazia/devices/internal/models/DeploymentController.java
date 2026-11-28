package pe.edu.pucp.tesis.spazia.devices.internal.models;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import tools.jackson.databind.JsonNode;

/**
 * Despliegues y reversiones (FE-65, SPEC-023 R14): {@code admin} en cualquier nodo (con TOTP) y {@code operator} por la ruta de su
 * espacio; consulta y aborto de cada <i>rollout</i> con la misma regla de visibilidad.
 */
@RestController
class DeploymentController extends ModelsEndpoint {

    private final RolloutService service;
    private final RolloutStore rollouts;

    DeploymentController(RolloutService service, RolloutStore rollouts) {
        this.service = service;
        this.rollouts = rollouts;
    }

    @PostMapping("/api/v1/model-deployments")
    ResponseEntity<?> deploy(@RequestBody JsonNode body, HttpServletRequest request) {
        Actor actor = require(ADMIN);
        requireTotp(request);
        return ResponseEntity.accepted().body(service.start(RolloutService.Request.parse(body), null, actor));
    }

    @PostMapping("/api/v1/spaces/{space_id}/model-deployments")
    ResponseEntity<?> deployInSpace(@PathVariable("space_id") UUID spaceId, @RequestBody JsonNode body) {
        Actor actor = requireSpace(spaceId);
        return ResponseEntity.accepted().body(service.start(RolloutService.Request.parse(body), spaceId, actor));
    }

    @GetMapping("/api/v1/model-deployments")
    Map<String, Object> list(@RequestParam(name = "cursor", required = false) String cursor,
                             @RequestParam(name = "limit", required = false) Integer limit) {
        Actor actor = require(STAFF);
        int size = limit == null ? 20 : limit;
        if (size < 1 || size > 100) {
            throw ModelError.invalid("limit", "El valor no es válido.");
        }
        Cursor before;
        try {
            before = cursor == null ? null : Cursor.decode(cursor);
        } catch (IllegalArgumentException e) {
            throw ModelError.invalid("cursor", "El cursor no es válido.");
        }
        UUID scope = "admin".equals(actor.role()) ? null : actor.userId();
        List<Map<String, Object>> rows = rollouts.page(scope, before == null ? null : before.ts(), before == null ? null : before.id(),
                size + 1);
        boolean more = rows.size() > size;
        List<Map<String, Object>> page = more ? rows.subList(0, size) : rows;
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("items", page);
        out.put("next_cursor", more ? new Cursor(Instant.parse((String) page.get(size - 1).get("requested_at")),
                (UUID) page.get(size - 1).get("model_deployment_id")).encode() : null);
        return out;
    }

    @GetMapping("/api/v1/model-rollouts/{rollout_id}")
    Map<String, Object> rollout(@PathVariable("rollout_id") UUID rolloutId) {
        Actor actor = require(STAFF);
        Map<String, Object> view = rollouts.rolloutView(rolloutId);
        if (!"admin".equals(actor.role())
                && !service.spacesOf(rolloutId).stream().allMatch(s -> s.map(this::seesSpace).orElse(false))) {
            throw ModelError.notFound();
        }
        return view;
    }

    @PostMapping("/api/v1/model-rollouts/{rollout_id}/abort")
    Map<String, Object> abort(@PathVariable("rollout_id") UUID rolloutId) {
        return service.abort(rolloutId, require(ADMIN));
    }

    @PostMapping("/api/v1/spaces/{space_id}/model-rollouts/{rollout_id}/abort")
    Map<String, Object> abortInSpace(@PathVariable("space_id") UUID spaceId, @PathVariable("rollout_id") UUID rolloutId) {
        Actor actor = requireSpace(spaceId);
        List<Optional<UUID>> spaces = service.spacesOf(rolloutId);
        if (spaces.isEmpty() || !spaces.stream().allMatch(s -> s.map(spaceId::equals).orElse(false))) {
            throw ModelError.notFound();
        }
        return service.abort(rolloutId, actor);
    }
}
