package pe.edu.pucp.tesis.spazia.occupancy.internal.validation;

import jakarta.servlet.http.HttpServletRequest;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.regex.Pattern;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import tools.jackson.databind.JsonNode;

/**
 * Conteo manual de una sesión de validación (FE-69, SPEC-024 R12): solo {@code admin} lo registra (DLT-017); 409 si la sesión aún no
 * tiene la captura del nodo y 422 si una zona no está en esa captura. Puntúa MAE y MAPE contra la media automática por zona.
 */
@RestController
class ManualCountController {

    private static final Pattern ZONE_NAME = Pattern.compile("^[a-z0-9_-]{1,40}$");

    private final ValidationStore store;
    private final ValidationAccess access;
    private final ProblemFactory problems;
    private final TransactionTemplate tx;

    ManualCountController(ValidationStore store, ValidationAccess access, ProblemFactory problems, TransactionTemplate tx) {
        this.store = store;
        this.access = access;
        this.problems = problems;
        this.tx = tx;
    }

    @PutMapping("/api/v1/spaces/{space_id}/validation-campaigns/{campaign_id}/sessions/{session_id}/manual-count")
    ResponseEntity<?> manualCount(@PathVariable("space_id") UUID spaceId, @PathVariable("campaign_id") UUID campaignId,
                                  @PathVariable("session_id") UUID sessionId, @RequestBody JsonNode body, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.deny(spaceId, ValidationAccess.ADMIN, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        var session = store.session(spaceId, campaignId, sessionId);
        if (session.isEmpty()) {
            return problems.response(request, 404, null);
        }
        Map<String, Integer> counts = new LinkedHashMap<>();
        List<FieldIssue> issues = new ArrayList<>();
        JsonNode raw = body.path("counts");
        if (!raw.isObject() || raw.size() < 1 || raw.size() > 20) {
            issues.add(new FieldIssue("counts", "Registra el conteo de entre 1 y 20 zonas."));
        } else {
            raw.properties().forEach(e -> {
                if (!ZONE_NAME.matcher(e.getKey()).matches() || !e.getValue().isInt() || e.getValue().asInt() < 0
                        || e.getValue().asInt() > 500) {
                    issues.add(new FieldIssue("counts/" + e.getKey(), "Indica un número entero de 0 a 500 para cada zona."));
                } else {
                    counts.put(e.getKey(), e.getValue().asInt());
                }
            });
        }
        if (body.path("observer_note").asString("").length() > 300) {
            issues.add(new FieldIssue("observer_note", "La nota admite hasta 300 caracteres."));
        }
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        if (!"captured".equals(session.get().state()) || session.get().auto() == null) {
            return problems.response(request, 409, List.of(new FieldIssue("session_id",
                    "Esta sesión aún no tiene la captura del nodo; registra el conteo manual cuando termine.")));
        }
        List<FieldIssue> unknown = counts.keySet().stream().filter(z -> !session.get().auto().containsKey(z))
                .map(z -> new FieldIssue("counts/" + z, "La zona no forma parte de la captura de esta sesión.")).toList();
        if (!unknown.isEmpty()) {
            return problems.response(request, 422, unknown);
        }
        Map<String, Double> means = new LinkedHashMap<>();
        session.get().auto().forEach((z, v) -> means.put(z, ((Number) v.get("mean")).doubleValue()));
        var score = ValidationScoring.session(means, counts);
        UUID actorId = ValidationAccess.actor().userId();
        tx.executeWithoutResult(t -> {
            store.saveManual(sessionId, counts, actorId, score);
            access.audit("occupancy.validation.manual_count", "validation_session", sessionId, spaceId, actorId,
                    Map.of("zones", counts.size()));
        });
        return ResponseEntity.ok().cacheControl(CacheControl.noStore())
                .body(ValidationViews.session(store.session(spaceId, campaignId, sessionId).orElseThrow()));
    }
}
