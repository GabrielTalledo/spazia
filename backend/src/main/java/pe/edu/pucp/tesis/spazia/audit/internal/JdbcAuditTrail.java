package pe.edu.pucp.tesis.spazia.audit.internal;

import java.time.Clock;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;
import java.util.UUID;
import org.slf4j.MDC;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.shared.logging.TraceIds;
import tools.jackson.databind.json.JsonMapper;

/** Inserta en {@code audit_log} con la hora del reloj inyectado y el correlation_id de la petición (AP-17); el detalle no lleva datos personales ni conversaciones. */
@Component
class JdbcAuditTrail implements AuditTrail {

    private final JdbcClient jdbc;
    private final JsonMapper mapper;
    private final Clock clock;

    JdbcAuditTrail(JdbcClient jdbc, JsonMapper mapper, Clock clock) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.clock = clock;
    }

    @Override
    public void system(String action, String entityType, UUID entityId, UUID spaceId, Map<String, Object> detail) {
        insert("system", null, action, entityType, entityId, spaceId, detail);
    }

    @Override
    public void user(String action, String entityType, UUID entityId, UUID spaceId, UUID actorId, Map<String, Object> detail) {
        insert("user", actorId, action, entityType, entityId, spaceId, detail);
    }

    private void insert(String kind, UUID actorId, String action, String entityType, UUID entityId, UUID spaceId,
                        Map<String, Object> detail) {
        jdbc.sql("""
                        INSERT INTO audit_log (ts, audit_log_id, actor_kind, actor_id, action, entity_type, entity_id, space_id, correlation_id, detail)
                        VALUES (:ts, gen_random_uuid(), :kind, :actor, :action, :type, :entity, :space, :correlation, CAST(:detail AS jsonb))
                        """)
                .param("ts", OffsetDateTime.ofInstant(clock.instant(), ZoneOffset.UTC)).param("kind", kind).param("actor", actorId)
                .param("action", action).param("type", entityType)
                .param("entity", entityId).param("space", spaceId)
                .param("correlation", TraceIds.parse(MDC.get("correlation_id"))).param("detail", mapper.writeValueAsString(detail))
                .update();
    }
}
