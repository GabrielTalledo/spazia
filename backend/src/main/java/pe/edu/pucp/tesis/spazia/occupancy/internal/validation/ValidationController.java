package pe.edu.pucp.tesis.spazia.occupancy.internal.validation;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.devices.CountingStatus;
import pe.edu.pucp.tesis.spazia.devices.ValidationNodes;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import pe.edu.pucp.tesis.spazia.space.ZoneCatalog;
import tools.jackson.databind.JsonNode;

/**
 * Campañas de validación del conteo (FE-69, SPEC-024 R11 y R12): crear, listar y cancelar; el conteo manual está en ManualCountController.
 * Solo {@code admin} escribe (DLT-017); {@code operator} y {@code admin} leen. La cobertura es la real: sesiones con conteo manual
 * sobre las planificadas, sin extrapolar. 403 si el espacio es visible pero fuera de alcance; 404 si es invisible o ajeno (DLT-037).
 */
@RestController
class ValidationController {

    private final ValidationStore store;
    private final ValidationAccess access;
    private final ValidationViews views;
    private final ProblemFactory problems;
    private final ObjectProvider<ZoneCatalog> zones;
    private final CountingStatus status;
    private final TransactionTemplate tx;
    private final Clock clock;
    private final ValidationNodes nodes;

    ValidationController(ValidationStore store, ValidationAccess access, ValidationViews views, ProblemFactory problems,
                         ObjectProvider<ZoneCatalog> zones, CountingStatus status, TransactionTemplate tx, Clock clock,
                         ValidationNodes nodes) {
        this.nodes = nodes;
        this.store = store;
        this.access = access;
        this.views = views;
        this.problems = problems;
        this.zones = zones;
        this.status = status;
        this.tx = tx;
        this.clock = clock;
    }

    @GetMapping("/api/v1/spaces/{space_id}/validation-campaigns")
    ResponseEntity<?> list(@PathVariable("space_id") UUID spaceId, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.deny(spaceId, ValidationAccess.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        List<Map<String, Object>> items = store.campaigns(spaceId).stream().map(c -> views.campaign(c, false)).toList();
        return ok(Map.of("items", items));
    }

    @GetMapping("/api/v1/spaces/{space_id}/validation-campaigns/{campaign_id}")
    ResponseEntity<?> get(@PathVariable("space_id") UUID spaceId, @PathVariable("campaign_id") UUID campaignId,
                          HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.deny(spaceId, ValidationAccess.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        return store.campaign(spaceId, campaignId).<ResponseEntity<?>>map(c -> ok(views.campaign(c, true)))
                .orElseGet(() -> problems.response(request, 404, null));
    }

    @PostMapping("/api/v1/spaces/{space_id}/validation-campaigns")
    ResponseEntity<?> create(@PathVariable("space_id") UUID spaceId, @RequestBody JsonNode body, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.deny(spaceId, ValidationAccess.ADMIN, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        List<FieldIssue> issues = validate(body);
        if (!issues.isEmpty()) {
            return problems.response(request, 400, issues);
        }
        UUID nodeId = UUID.fromString(body.path("node_id").asString());
        if (!nodes.isAssigned(spaceId, nodeId)) {
            return problems.response(request, 404, null);
        }
        Optional<Integer> zonesVersion = zones.stream().findFirst().flatMap(z -> z.currentZonesVersion(spaceId));
        if (zonesVersion.isEmpty()) {
            return problems.response(request, 409, "zones_not_published", List.of(new FieldIssue("zones",
                    "El espacio aún no tiene zonas de conteo publicadas; publícalas antes de planificar la validación.")));
        }
        if (!status.isOperational(nodeId) || store.hasOpenCampaign(nodeId)) {
            return problems.response(request, 409, List.of(new FieldIssue("node_id",
                    "El nodo no tiene el conteo operativo o ya tiene una campaña de validación abierta.")));
        }
        UUID campaignId = UUID.randomUUID();
        List<ValidationStore.Session> sessions = new ArrayList<>();
        for (JsonNode s : body.path("sessions")) {
            sessions.add(new ValidationStore.Session(UUID.randomUUID(), Instant.parse(s.path("starts_at").asString()),
                    s.path("duration_s").asInt(), "scheduled", null, null, null, null, null, null));
        }
        int every = body.path("every_s").isMissingNode() ? 15 : body.path("every_s").asInt();
        Actor actor = ValidationAccess.actor();
        var campaign = new ValidationStore.Campaign(campaignId, spaceId, nodeId, body.path("name").asString(), "planned",
                nodes.modelVersionId(nodeId).orElse(null), zonesVersion.get(), every, actor.userId(), clock.instant());
        tx.executeWithoutResult(t -> {
            store.insertCampaign(campaign, sessions);
            access.audit("occupancy.validation.created", "validation_campaign", campaignId, spaceId, actor.userId(),
                    Map.of("node_id", nodeId.toString(), "sessions", sessions.size()));
        });
        return ResponseEntity.status(201).cacheControl(CacheControl.noStore())
                .body(views.campaign(store.campaign(spaceId, campaignId).orElseThrow(), true));
    }

    @PostMapping("/api/v1/spaces/{space_id}/validation-campaigns/{campaign_id}/cancel")
    ResponseEntity<?> cancel(@PathVariable("space_id") UUID spaceId, @PathVariable("campaign_id") UUID campaignId,
                             HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = access.deny(spaceId, ValidationAccess.ADMIN, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        var campaign = store.campaign(spaceId, campaignId);
        if (campaign.isEmpty()) {
            return problems.response(request, 404, null);
        }
        if (!Set.of("planned", "running").contains(campaign.get().state())) {
            return problems.response(request, 409, List.of(new FieldIssue("state", "La campaña ya terminó o fue cancelada.")));
        }
        UUID actorId = ValidationAccess.actor().userId();
        tx.executeWithoutResult(t -> {
            store.setCampaignState(campaignId, "cancelled");
            store.expirePendingSessions(campaignId);
            access.audit("occupancy.validation.cancelled", "validation_campaign", campaignId, spaceId, actorId, Map.of());
        });
        return ok(views.campaign(store.campaign(spaceId, campaignId).orElseThrow(), true));
    }

    private static List<FieldIssue> validate(JsonNode body) {
        List<FieldIssue> issues = new ArrayList<>();
        try {
            UUID.fromString(body.path("node_id").asString(""));
        } catch (IllegalArgumentException e) {
            issues.add(new FieldIssue("node_id", "Elige el nodo que se va a validar."));
        }
        int name = body.path("name").asString("").length();
        if (name < 1 || name > 80) {
            issues.add(new FieldIssue("name", "El nombre debe tener entre 1 y 80 caracteres."));
        }
        JsonNode sessions = body.path("sessions");
        if (!sessions.isArray() || sessions.size() < 1 || sessions.size() > 30) {
            issues.add(new FieldIssue("sessions", "Planifica entre 1 y 30 sesiones."));
        } else {
            for (int i = 0; i < sessions.size(); i++) {
                int d = sessions.get(i).path("duration_s").asInt(0);
                if (d < 60 || d > 3600 || !validInstant(sessions.get(i).path("starts_at").asString(""))) {
                    issues.add(new FieldIssue("sessions/" + i, "Cada sesión necesita una fecha de inicio y una duración de 60 a 3600 s."));
                }
            }
        }
        if (!body.path("every_s").isMissingNode() && (body.path("every_s").asInt(0) < 5 || body.path("every_s").asInt(0) > 60)) {
            issues.add(new FieldIssue("every_s", "El intervalo de muestreo debe estar entre 5 y 60 s."));
        }
        return issues;
    }

    private static boolean validInstant(String text) {
        try {
            Instant.parse(text);
            return true;
        } catch (DateTimeParseException e) {
            return false;
        }
    }

    private static ResponseEntity<?> ok(Object body) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).body(body);
    }
}
