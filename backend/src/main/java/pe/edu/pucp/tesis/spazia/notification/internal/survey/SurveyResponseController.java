package pe.edu.pucp.tesis.spazia.notification.internal.survey;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.support.TransactionTemplate;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.notification.internal.ApiSupport;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import tools.jackson.databind.JsonNode;

/**
 * Respuesta única y resultados agregados (FE-38, SPEC-026 R10 a R12): la respuesta se guarda sin identidad y sin auditoría por
 * persona; con menos de 5 respuestas solo se informa el total.
 */
@RestController
class SurveyResponseController {

    static final int MIN_RESPONSES = 5;
    private static final String BASE = "/api/v1/spaces/{space_id}/surveys/{survey_id}";

    private final ApiSupport api;
    private final SurveyStore store;
    private final SurveyAnswers answers;
    private final SurveyParticipation participation;
    private final TransactionTemplate tx;
    private final Clock clock;

    SurveyResponseController(ApiSupport api, SurveyStore store, SurveyAnswers answers, SurveyParticipation participation,
                             TransactionTemplate tx, Clock clock) {
        this.api = api;
        this.store = store;
        this.answers = answers;
        this.participation = participation;
        this.tx = tx;
        this.clock = clock;
    }

    @PostMapping(BASE + "/responses")
    ResponseEntity<?> submit(@PathVariable("space_id") UUID space, @PathVariable("survey_id") UUID id,
                             @RequestBody(required = false) JsonNode body, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = api.denied(space, Set.of("user"), request);
        if (denied.isPresent()) {
            return denied.get();
        }
        UUID user = ApiSupport.actor().map(Actor::userId).orElseThrow();
        try {
            return tx.execute(s -> record(space, id, user, body, request));
        } catch (SurveyInput.Invalid e) {
            return api.invalid(request, e.code, e.field, e.getMessage());
        }
    }

    /** Participación y respuesta se confirman juntas o ninguna. */
    private ResponseEntity<?> record(UUID space, UUID id, UUID user, JsonNode body, HttpServletRequest request) {
        Instant now = clock.instant();
        SurveyStore.Survey survey = store.lockShared(space, id, now).orElse(null);
        if (survey == null) {
            return api.problem(request, 404, null);
        }
        if (!"open".equals(survey.status())) {
            return api.problem(request, 409, "survey_not_open");
        }
        SurveyInput.fields(body, Set.of("answers"));
        Map<String, Integer> given = SurveyInput.answers(body.path("answers"), store.questions(id));
        if (!participation.register(space, id, user)) {
            return api.problem(request, 409, "already_answered");
        }
        answers.add(space, id, given);
        return ResponseEntity.noContent().build();
    }

    @GetMapping(BASE + "/results")
    ResponseEntity<?> results(@PathVariable("space_id") UUID space, @PathVariable("survey_id") UUID id, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = api.denied(space, ApiSupport.STAFF, request);
        if (denied.isPresent()) {
            return denied.get();
        }
        if (store.find(space, id, clock.instant()).isEmpty()) {
            return api.problem(request, 404, null);
        }
        long total = answers.count(id);
        boolean suppressed = total < MIN_RESPONSES;
        Map<UUID, Map<Integer, Integer>> tallies = suppressed ? Map.of() : answers.tallies(id);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("response_count", total);
        out.put("suppressed", suppressed);
        out.put("questions", store.questions(id).stream()
                .map(q -> aggregate(q, suppressed ? null : tallies.getOrDefault(q.id(), Map.of()))).toList());
        return ResponseEntity.ok(out);
    }

    /** Conteo por opción o punto de la escala y, en escala, la media; ambos nulos si el resultado está suprimido. */
    private static Map<String, Object> aggregate(SurveyInput.Question question, Map<Integer, Integer> tally) {
        List<Integer> counts = null;
        Double mean = null;
        if (tally != null) {
            counts = new ArrayList<>();
            long sum = 0;
            long n = 0;
            int first = question.scale() ? 1 : 0;
            for (int value = first; value < first + question.choices(); value++) {
                int c = tally.getOrDefault(value, 0);
                counts.add(c);
                sum += (long) value * c;
                n += c;
            }
            mean = question.scale() && n > 0 ? Math.round(sum * 100.0 / n) / 100.0 : null;
        }
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("question_id", question.id());
        m.put("counts", counts);
        m.put("mean", mean);
        return m;
    }
}
