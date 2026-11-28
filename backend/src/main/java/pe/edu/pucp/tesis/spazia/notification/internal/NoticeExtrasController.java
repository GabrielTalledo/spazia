package pe.edu.pucp.tesis.spazia.notification.internal;

import jakarta.servlet.http.HttpServletRequest;
import java.time.Clock;
import java.time.OffsetDateTime;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.notification.internal.email.EmailDates;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.shared.web.ProblemFactory;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import tools.jackson.databind.JsonNode;

/** Avisos vigentes de la persona y vista previa de una audiencia, que solo devuelve conteos (SPEC-021 R3, R5). */
@RestController
class NoticeExtrasController {

    private static final Set<String> ALL = Set.of("user", "operator", "admin");

    private record Mine(UUID noticeId, UUID spaceId, String spaceName, String kind, String title, String body, OffsetDateTime published,
                        OffsetDateTime expires) {
    }

    private final JdbcClient jdbc;
    private final SpaceAccessPolicy policy;
    private final ProblemFactory problems;
    private final NoticeAudiences audiences;
    private final NotificationStore store;
    private final Clock clock;
    private final int dailyLimit;

    NoticeExtrasController(JdbcClient jdbc, SpaceAccessPolicy policy, ProblemFactory problems, NoticeAudiences audiences,
                           NotificationStore store, Clock clock,
                           @Value("${spazia.notification.email.daily-budget:80}") int dailyLimit) {
        this.jdbc = jdbc;
        this.policy = policy;
        this.problems = problems;
        this.audiences = audiences;
        this.store = store;
        this.clock = clock;
        this.dailyLimit = dailyLimit;
    }

    @GetMapping("/api/v1/me/notices")
    ResponseEntity<?> mine(@RequestParam(name = "space_id", required = false) UUID space,
                           @RequestParam(name = "limit", defaultValue = "20") int limit, HttpServletRequest request) {
        var me = InboxController.actor();
        if (me.isEmpty()) {
            return problems.response(request, 403, null);
        }
        if (limit < 1 || limit > 50) {
            return problems.response(request, 400, List.of(new FieldIssue("limit", "El tamaño debe estar entre 1 y 50.")));
        }
        List<Mine> candidates = jdbc.sql("""
                        SELECT n.notice_id, n.space_id, s.name, n.kind, n.title, n.body, n.published_at, n.expires_at
                          FROM notice n JOIN space s ON s.space_id = n.space_id
                         WHERE n.status = 'published' AND (n.expires_at IS NULL OR n.expires_at > :now)
                           AND (CAST(:space AS uuid) IS NULL OR n.space_id = CAST(:space AS uuid))
                           AND (n.audience_kind IS NULL OR EXISTS (SELECT 1 FROM notice_recipient r
                                WHERE r.notice_id = n.notice_id AND r.app_user_id = :me))
                         ORDER BY n.published_at DESC, n.notice_id LIMIT 200
                        """)
                .param("now", NotificationStore.utc(clock.instant())).param("space", space).param("me", me.get().userId())
                .query((rs, i) -> new Mine(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3), rs.getString(4),
                        rs.getString(5), rs.getString(6), rs.getObject(7, OffsetDateTime.class), rs.getObject(8, OffsetDateTime.class)))
                .list();
        return ResponseEntity.ok(Map.of("items", candidates.stream()
                .filter(n -> policy.check(n.spaceId(), ALL) == SpaceAccessPolicy.Decision.ALLOWED)
                .limit(limit).map(NoticeExtrasController::view).toList()));
    }

    @PostMapping("/api/v1/spaces/{space_id}/notice-audience-preview")
    ResponseEntity<?> preview(@PathVariable("space_id") UUID space, @RequestBody JsonNode body, HttpServletRequest request) {
        var decision = policy.check(space, Set.of("operator", "admin"));
        if (decision != SpaceAccessPolicy.Decision.ALLOWED) {
            return problems.response(request, decision == SpaceAccessPolicy.Decision.NOT_VISIBLE ? 404 : 403, null);
        }
        NoticeAudiences.Audience audience;
        try {
            audience = NoticeInput.audience(body);
        } catch (NoticeInput.Invalid e) {
            return problems.response(request, 400, e.code(), e.issues());
        }
        var now = clock.instant();
        var people = audiences.resolve(space, audience, now).keySet();
        long mails = people.stream().filter(audiences::wantsEmail).count();
        int[] budget = store.budget(now.atZone(EmailDates.LIMA).toLocalDate(), dailyLimit);
        // budget = {límite diario, usados hoy}; lo disponible nunca es negativo.
        int available = Math.max(0, budget[0] - budget[1]);
        return ResponseEntity.ok(Map.of("recipient_count", people.size(), "email_count", mails, "over_budget", mails > available));
    }

    private static Map<String, Object> view(Mine n) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("notice_id", n.noticeId());
        m.put("space_id", n.spaceId());
        m.put("space_name", n.spaceName());
        m.put("kind", n.kind());
        m.put("title", n.title());
        m.put("body", n.body());
        m.put("published_at", n.published().toInstant().toString());
        m.put("expires_at", n.expires() == null ? null : n.expires().toInstant().toString());
        return m;
    }
}
