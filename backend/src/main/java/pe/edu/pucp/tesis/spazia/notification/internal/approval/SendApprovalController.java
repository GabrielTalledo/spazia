package pe.edu.pucp.tesis.spazia.notification.internal.approval;

import jakarta.servlet.http.HttpServletRequest;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.http.ResponseEntity;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import pe.edu.pucp.tesis.spazia.notification.internal.ApiSupport;
import pe.edu.pucp.tesis.spazia.shared.Cursor;
import tools.jackson.databind.JsonNode;

/** Bandeja de aprobaciones de envíos masivos, solo para {@code admin} (FE-34, SPEC-026 R3 y R5). */
@RestController
class SendApprovalController {

    private static final Set<String> STATUSES = Set.of("pending", "approved", "rejected", "expired");
    private static final String SELECT = "SELECT a.approval_id, a.subject_kind, a.subject_id, a.space_id, a.audience_count, "
            + "u.display_name, a.requested_at, a.status, a.decided_at, a.reason FROM send_approval a "
            + "JOIN app_user u ON u.app_user_id = a.requested_by ";

    private record Row(UUID id, String kind, UUID subject, UUID space, int audience, String requestedBy, Instant requestedAt,
                       String status, String decidedAt, String reason) {
    }

    private final ApprovalService approvals;
    private final ApiSupport api;
    private final JdbcClient jdbc;

    SendApprovalController(ApprovalService approvals, ApiSupport api, JdbcClient jdbc) {
        this.approvals = approvals;
        this.api = api;
        this.jdbc = jdbc;
    }

    @GetMapping("/api/v1/send-approvals")
    ResponseEntity<?> list(@RequestParam(name = "status", required = false) String status,
                           @RequestParam(name = "cursor", required = false) String cursor,
                           @RequestParam(name = "limit", defaultValue = "50") int limit, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = api.requireRole("admin", request);
        if (denied.isPresent()) {
            return denied.get();
        }
        if (status != null && !STATUSES.contains(status)) {
            return api.invalid(request, null, "status", "Elige pendiente, aprobada, rechazada o vencida.");
        }
        approvals.expireNow();
        return api.page(cursor, limit, request, (ts, id, size) -> page(status, ts, id, size),
                r -> new Cursor(r.requestedAt(), r.id()), this::view);
    }

    @PostMapping("/api/v1/send-approvals/{approval_id}/approve")
    ResponseEntity<?> approve(@PathVariable("approval_id") UUID id, HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = api.requireRole("admin", request);
        if (denied.isPresent()) {
            return denied.get();
        }
        return answer(approvals.approve(id, ApiSupport.actor().orElseThrow().userId()), id, request);
    }

    @PostMapping("/api/v1/send-approvals/{approval_id}/reject")
    ResponseEntity<?> reject(@PathVariable("approval_id") UUID id, @RequestBody(required = false) JsonNode body,
                             HttpServletRequest request) {
        Optional<ResponseEntity<?>> denied = api.requireRole("admin", request);
        if (denied.isPresent()) {
            return denied.get();
        }
        String reason = body == null ? "" : body.path("reason").asString("").trim();
        if (reason.isEmpty() || reason.length() > 300) {
            return api.invalid(request, null, "reason", "Escribe el motivo en 300 caracteres como máximo.");
        }
        return answer(approvals.reject(id, ApiSupport.actor().orElseThrow().userId(), reason), id, request);
    }

    private ResponseEntity<?> answer(ApprovalService.Decision decision, UUID id, HttpServletRequest request) {
        return switch (decision) {
            case NOT_FOUND -> api.problem(request, 404, null);
            case NOT_PENDING -> api.problem(request, 409, "approval_not_pending");
            case DONE -> ResponseEntity.ok(view(jdbc.sql(SELECT + "WHERE a.approval_id = ?").param(id)
                    .query(SendApprovalController::row).single()));
        };
    }

    private List<Row> page(String status, Instant beforeTs, UUID beforeId, int size) {
        return jdbc.sql(SELECT + "WHERE (CAST(:status AS text) IS NULL OR a.status = :status) AND (CAST(:ts AS timestamptz) IS NULL "
                        + "OR (a.requested_at, a.approval_id) < (CAST(:ts AS timestamptz), CAST(:id AS uuid))) "
                        + "ORDER BY a.requested_at DESC, a.approval_id DESC LIMIT :n")
                .param("status", status).param("ts", beforeTs == null ? null : beforeTs.atOffset(ZoneOffset.UTC))
                .param("id", beforeId).param("n", size).query(SendApprovalController::row).list();
    }

    private static Row row(ResultSet rs, int i) throws SQLException {
        OffsetDateTime decided = rs.getObject(9, OffsetDateTime.class);
        return new Row(rs.getObject(1, UUID.class), rs.getString(2), rs.getObject(3, UUID.class), rs.getObject(4, UUID.class),
                rs.getInt(5), rs.getString(6), rs.getObject(7, OffsetDateTime.class).toInstant(), rs.getString(8),
                decided == null ? null : decided.toInstant().toString(), rs.getString(10));
    }

    private Map<String, Object> view(Row r) {
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("approval_id", r.id());
        m.put("subject_kind", r.kind());
        m.put("subject_id", r.subject());
        m.put("space_id", r.space());
        m.put("title", approvals.title(r.kind(), r.subject()));
        m.put("audience_count", r.audience());
        m.put("requested_by_display", r.requestedBy());
        m.put("requested_at", r.requestedAt().toString());
        m.put("status", r.status());
        m.put("decided_at", r.decidedAt());
        m.put("reason", r.reason());
        return m;
    }
}
