package pe.edu.pucp.tesis.spazia.notification.internal;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import pe.edu.pucp.tesis.spazia.assistant.api.NoticeDrafts;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.booking.ClosureCommands;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import tools.jackson.databind.json.JsonMapper;

/**
 * Borradores del asistente (SPEC-028 R9, FE-73, INV-09): valida el pedido con el mismo lector de {@code create_notice} y lo inserta en
 * {@code draft} con origen {@code assistant}; no publica, no planifica entregas ni crea filas en {@code notification}. La persona lo
 * revisa y publica desde la gestión de avisos.
 */
@Component
class AssistantNoticeDrafts implements NoticeDrafts {

    private final JdbcClient jdbc;
    private final AuditTrail audit;
    private final ClosureCommands closures;
    private final JsonMapper json;

    AssistantNoticeDrafts(JdbcClient jdbc, AuditTrail audit, ClosureCommands closures, JsonMapper json) {
        this.jdbc = jdbc;
        this.audit = audit;
        this.closures = closures;
        this.json = json;
    }

    @Override
    public Reading read(UUID spaceId, Map<String, Object> body) {
        NoticeActionInput.Parsed parsed = NoticeActionInput.parse(body, false, json);
        if (!parsed.issues().isEmpty()) {
            return new Reading(null, 400, parsed.issues());
        }
        NoticeActionInput in = parsed.input();
        if (in.closureId() != null && !closures.closureExists(spaceId, in.closureId())) {
            return new Reading(null, 404, List.of(new FieldIssue(NoticeActionInput.CLOSURE_FIELD, NoticeActionInput.CLOSURE_MISSING)));
        }
        NoticeAudiences.Audience a = in.audience();
        return new Reading(new DraftFact(in.kind(), in.summary(), in.startsAt(), in.endsAt(), in.closureId(), a.kind(), a.from(), a.to()),
                200, List.of());
    }

    @Override
    @Transactional
    public DraftRef createDraft(UUID spaceId, UUID authorId, DraftContent c) {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO notice (notice_id, space_id, kind, title, body, closure_id, status, audience_kind, audience_from, audience_to,
                                    send_email, origin)
                VALUES (?, ?, ?, ?, ?, ?, 'draft', ?, ?, ?, false, 'assistant')
                """).params(id, spaceId, c.kind(), c.title(), c.body(), c.closureId(), c.audienceKind(), utc(c.audienceFrom()),
                utc(c.audienceTo())).update();
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("status", "draft");
        detail.put("kind", c.kind());
        detail.put("origin", "assistant");
        audit.user("notice.created", "notice", id, spaceId, authorId, detail);
        return new DraftRef(id);
    }

    private static OffsetDateTime utc(java.time.Instant at) {
        return at == null ? null : OffsetDateTime.ofInstant(at, ZoneOffset.UTC);
    }
}
