package pe.edu.pucp.tesis.spazia.notification.internal;

import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;
import pe.edu.pucp.tesis.spazia.assistant.api.NoticeDrafts;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;

/**
 * Borradores del asistente (SPEC-028 R9, FE-73, INV-09): inserta el aviso en {@code draft} con origen {@code assistant}; no publica,
 * no planifica entregas ni crea filas en {@code notification}. La persona lo revisa y publica desde la gestión de avisos.
 */
@Component
class AssistantNoticeDrafts implements NoticeDrafts {

    private final JdbcClient jdbc;
    private final AuditTrail audit;

    AssistantNoticeDrafts(JdbcClient jdbc, AuditTrail audit) {
        this.jdbc = jdbc;
        this.audit = audit;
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
