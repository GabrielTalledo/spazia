package pe.edu.pucp.tesis.spazia.devices.internal.models;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import tools.jackson.databind.JsonNode;

/**
 * Actualizaciones del agente por etapas (FE-57; SPEC-023 R18; SPEC-027 R8 a R12): solo {@code admin}; crearlas y promoverlas
 * exige TOTP (03 D-09); abortar no, para poder detener un despliegue sin demora.
 */
@RestController
@RequestMapping("/api/v1/agent-deployments")
class AgentDeploymentController extends ModelsEndpoint {

    private final AgentDeploymentService service;

    AgentDeploymentController(AgentDeploymentService service) {
        this.service = service;
    }

    @GetMapping
    Map<String, Object> list() {
        require(ADMIN);
        return Map.of("items", service.list());
    }

    @PostMapping
    ResponseEntity<?> create(@RequestBody JsonNode body, HttpServletRequest request) {
        Actor actor = require(ADMIN);
        requireTotp(request);
        limitWrites(actor);
        return ResponseEntity.status(201).body(service.create(body, actor));
    }

    @GetMapping("/{agent_deployment_id}")
    Map<String, Object> get(@PathVariable("agent_deployment_id") UUID id) {
        require(ADMIN);
        return service.get(id);
    }

    @PostMapping("/{agent_deployment_id}/promote")
    Map<String, Object> promote(@PathVariable("agent_deployment_id") UUID id, HttpServletRequest request) {
        Actor actor = require(ADMIN);
        requireTotp(request);
        limitWrites(actor);
        return service.promote(id, actor);
    }

    @PostMapping("/{agent_deployment_id}/abort")
    Map<String, Object> abort(@PathVariable("agent_deployment_id") UUID id) {
        Actor actor = require(ADMIN);
        limitWrites(actor);
        return service.abort(id, actor);
    }
}
