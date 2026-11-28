package pe.edu.pucp.tesis.spazia.devices.internal.models;

import jakarta.servlet.http.HttpServletRequest;
import java.util.List;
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

/** Rutas del registro de modelos (FE-64): leer es de {@code operator} y {@code admin}; escribir, solo de {@code admin}. */
@RestController
@RequestMapping("/api/v1/model-versions")
class ModelVersionController extends ModelsEndpoint {

    private static final ReleaseKind KIND = ReleaseKind.MODEL;

    private final ReleaseService service;
    private final ReleaseStore releases;

    ModelVersionController(ReleaseService service, ReleaseStore releases) {
        this.service = service;
        this.releases = releases;
    }

    @GetMapping
    List<Map<String, Object>> list() {
        require(STAFF);
        return releases.list(KIND);
    }

    @PostMapping
    ResponseEntity<?> register(@RequestBody JsonNode body) {
        return ResponseEntity.status(201).body(service.register(KIND, body, require(ADMIN)));
    }

    @GetMapping("/{model_version_id}")
    Map<String, Object> get(@PathVariable("model_version_id") UUID id) {
        require(STAFF);
        return releases.view(KIND, id);
    }

    @GetMapping("/{model_version_id}/manifest")
    ResponseEntity<byte[]> manifest(@PathVariable("model_version_id") UUID id) {
        require(ADMIN);
        byte[] manifest = releases.get(KIND, id).manifest();
        if (manifest == null) {
            throw ModelError.notFound();
        }
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).cacheControl(CacheControl.noStore()).body(manifest);
    }

    @PostMapping("/{model_version_id}/artifact/verify")
    Map<String, Object> verify(@PathVariable("model_version_id") UUID id) {
        require(ADMIN);
        return service.verifyArtifact(KIND, id);
    }

    @PutMapping("/{model_version_id}/signature")
    Map<String, Object> sign(@PathVariable("model_version_id") UUID id, @RequestBody JsonNode body) {
        return service.sign(KIND, id, body.path("signature").asString(""), require(ADMIN));
    }

    @PutMapping("/{model_version_id}/metrics")
    Map<String, Object> metrics(@PathVariable("model_version_id") UUID id, @RequestBody JsonNode body) {
        return service.setMetrics(id, body, require(ADMIN));
    }

    @PostMapping("/{model_version_id}/approve")
    Map<String, Object> approve(@PathVariable("model_version_id") UUID id, HttpServletRequest request) {
        var actor = require(ADMIN);
        requireTotp(request);
        return service.approve(KIND, id, actor);
    }

    @PostMapping("/{model_version_id}/retire")
    Map<String, Object> retire(@PathVariable("model_version_id") UUID id) {
        return service.retire(id, require(ADMIN));
    }
}
