package pe.edu.pucp.tesis.spazia.devices.internal.models;

import jakarta.servlet.http.HttpServletRequest;
import java.util.Map;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import tools.jackson.databind.JsonNode;

/** Actualizaciones del agente por etapas (FE-57, SPEC-023 R18): solo {@code admin}; crearlas exige TOTP (03 D-09). */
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
        return ResponseEntity.status(201).body(service.create(body, actor));
    }
}
