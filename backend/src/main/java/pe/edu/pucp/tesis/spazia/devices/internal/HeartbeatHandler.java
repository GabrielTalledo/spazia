package pe.edu.pucp.tesis.spazia.devices.internal;

import java.sql.Types;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.devices.HandlerResult;
import pe.edu.pucp.tesis.spazia.devices.NodeMessage;
import pe.edu.pucp.tesis.spazia.devices.NodeMessageHandler;
import tools.jackson.databind.JsonNode;

/**
 * Registra el latido en {@code node_heartbeat} (clave natural, ON CONFLICT DO NOTHING, INV-02) y avanza {@code node.last_seen_at}
 * de forma monótona (decisión 11, RF-06). El paso a «en línea» lo marca {@link LinkService}.
 */
@Component
class HeartbeatHandler implements NodeMessageHandler {

    private final JdbcClient jdbc;
    private final LinkService link;

    HeartbeatHandler(JdbcClient jdbc, LinkService link) {
        this.jdbc = jdbc;
        this.link = link;
    }

    @Override
    public String kind() {
        return "heartbeat";
    }

    @Override
    public HandlerResult handle(NodeMessage m) {
        JsonNode b = m.body();
        OffsetDateTime ts = utc(Instant.parse(b.path("ts").asString()));
        int rows = jdbc.sql("""
                        INSERT INTO node_heartbeat (node_id, ts, msg_id, uptime_s, cpu_pct, mem_pct, disk_pct, soc_temp_c, throttled,
                            queue_depth, link_type, rssi_dbm, agent_version, config_version, model_version, inference_p95_ms,
                            valid_capture_ratio, ingested_at)
                        VALUES (:node, :ts, :msg, :uptime, :cpu, :mem, :disk, :temp, :throttled, :queue, :link, :rssi, :agent,
                            :config, :model, :inference, :capture, :received)
                        ON CONFLICT (node_id, ts) DO NOTHING
                        """)
                .param("node", m.nodeId()).param("ts", ts).param("msg", m.msgId())
                .param("uptime", b.path("uptime_s").asInt()).param("cpu", b.path("cpu_pct").asDouble())
                .param("mem", b.path("mem_pct").asDouble()).param("disk", b.path("disk_pct").asDouble())
                .param("temp", b.path("soc_temp_c").asDouble()).param("throttled", b.path("throttled").asBoolean())
                .param("queue", b.path("queue_depth").asInt()).param("link", b.path("link_type").asString())
                .param("rssi", nullableInt(b.get("rssi_dbm")), Types.SMALLINT)
                .param("agent", b.path("agent_version").asString()).param("config", m.configVersion())
                .param("model", nullableText(b.get("model_version")), Types.VARCHAR)
                .param("inference", nullableDouble(b.get("inference_p95_ms")), Types.REAL)
                .param("capture", nullableDouble(b.get("valid_capture_ratio")), Types.REAL)
                .param("received", utc(m.receivedAt()))
                .update();
        if (rows == 0) {
            return HandlerResult.duplicate();
        }
        jdbc.sql("""
                        UPDATE node SET
                            agent_version = CASE WHEN last_seen_at IS NULL OR last_seen_at <= :r THEN :agent ELSE agent_version END,
                            config_version = CASE WHEN last_seen_at IS NULL OR last_seen_at <= :r THEN :config ELSE config_version END,
                            last_seen_at = GREATEST(COALESCE(last_seen_at, :r), :r),
                            updated_at = now()
                        WHERE node_id = :node
                        """)
                .param("r", utc(m.receivedAt())).param("agent", b.path("agent_version").asString())
                .param("config", m.configVersion()).param("node", m.nodeId()).update();
        link.markOnline(m.nodeId(), m.spaceId(), m.receivedAt());
        return HandlerResult.created(1);
    }

    static OffsetDateTime utc(Instant instant) {
        return OffsetDateTime.ofInstant(instant, ZoneOffset.UTC);
    }

    private static Integer nullableInt(JsonNode n) {
        return n == null || n.isNull() ? null : n.asInt();
    }

    private static Double nullableDouble(JsonNode n) {
        return n == null || n.isNull() ? null : n.asDouble();
    }

    private static String nullableText(JsonNode n) {
        return n == null || n.isNull() ? null : n.asString();
    }
}
