package pe.edu.pucp.tesis.spazia.devices.internal.models;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import tools.jackson.databind.JsonNode;

/** Rutas de las versiones firmadas del agente (SPEC-023 R18, FE-57): mismo ciclo que los modelos, sin métricas y solo {@code admin}. */
@RestController
@RequestMapping("/api/v1/agent-releases")
class AgentReleaseController extends ModelsEndpoint {

    private static final ReleaseKind KIND = ReleaseKind.AGENT;

    private final ReleaseService service;
    private final ReleaseStore releases;

    AgentReleaseController(ReleaseService service, ReleaseStore releases) {
        this.service = service;
        this.releases = releases;
    }

    @GetMapping
    Map<String, Object> list() {
        require(ADMIN);
        return Map.of("items", releases.list(KIND).stream().map(view -> service.withParams(KIND, view)).toList());
    }

    @PostMapping
    ResponseEntity<?> register(@RequestBody JsonNode body) {
        return ResponseEntity.status(201).body(service.register(KIND, body, require(ADMIN)));
    }

    @GetMapping("/{agent_release_id}/manifest")
    ResponseEntity<byte[]> manifest(@PathVariable("agent_release_id") UUID id) {
        require(ADMIN);
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).cacheControl(CacheControl.noStore())
                .body(releases.get(KIND, id).manifest());
    }

    @PostMapping("/{agent_release_id}/artifact/verify")
    Map<String, Object> verify(@PathVariable("agent_release_id") UUID id) {
        require(ADMIN);
        return service.withParams(KIND, service.verifyArtifact(KIND, id));
    }

    @PutMapping("/{agent_release_id}/signature")
    Map<String, Object> sign(@PathVariable("agent_release_id") UUID id, @RequestBody JsonNode body) {
        return service.withParams(KIND, service.sign(KIND, id, body.path("signature").asString(""), require(ADMIN)));
    }

    @PostMapping("/{agent_release_id}/approve")
    Map<String, Object> approve(@PathVariable("agent_release_id") UUID id, HttpServletRequest request) {
        var actor = require(ADMIN);
        requireTotp(request);
        return service.withParams(KIND, service.approve(KIND, id, actor));
    }
}
