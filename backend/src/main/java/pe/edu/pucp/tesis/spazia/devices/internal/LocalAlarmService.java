package pe.edu.pucp.tesis.spazia.devices.internal;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionDefinition;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.audit.AuditTrail;
import pe.edu.pucp.tesis.spazia.devices.LocalAlarms;
import tools.jackson.databind.json.JsonMapper;

/**
 * Alarma local por regla (FE-100, F-02): emite órdenes de origen {@code system} con el {@code alert_id} como origen. La vigencia la
 * fija la clase del catálogo (SD-04, DLT-016). La idempotencia por episodio descansa en {@code uq_command_system_origin}; cada orden va
 * en su propia transacción, para que un choque con una entrega simultánea no anule las demás ni la transacción de quien llama.
 */
@Component
class LocalAlarmService implements LocalAlarms {

    private static final Set<String> SEVERITIES = Set.of("info", "warning", "critical");
    private static final Set<String> STYLES = Set.of("announcement", "info", "caution", "warning", "alert");
    /** El aviso dura hasta clear_display; 3600 s es el tope del contrato command.v1 por si la orden de cierre no llega. */
    private static final int DISPLAY_TTL_S = 3600;
    private static final int SOUND_REPETITIONS = 3;

    private final CommandService commands;
    private final DisplayMessageStore nodes;
    private final JdbcClient jdbc;
    private final JsonMapper json;
    private final AuditTrail audit;
    private final TransactionTemplate own;

    LocalAlarmService(CommandService commands, DisplayMessageStore nodes, JdbcClient jdbc, JsonMapper json, AuditTrail audit,
                      PlatformTransactionManager transactions) {
        this.commands = commands;
        this.nodes = nodes;
        this.jdbc = jdbc;
        this.json = json;
        this.audit = audit;
        this.own = new TransactionTemplate(transactions);
        this.own.setPropagationBehavior(TransactionDefinition.PROPAGATION_REQUIRES_NEW);
    }

    @Override
    public int raise(UUID spaceId, UUID alertId, String severity, String style, String text, boolean sound) {
        if (!SEVERITIES.contains(severity) || text == null || text.isBlank() || text.length() > 140
                || style != null && !STYLES.contains(style)) {
            throw new IllegalArgumentException("Aviso local inválido: severidad info, warning o critical y texto de 1 a 140 caracteres.");
        }
        int issued = 0;
        for (UUID node : nodes.nodesOf(spaceId)) {
            Map<String, Object> display = new LinkedHashMap<>();
            display.put("text", text);
            display.put("severity", severity);
            display.put("ttl_s", DISPLAY_TTL_S);
            if (style != null) {
                display.put("style", style);
            }
            issued += issue(node, spaceId, alertId, "display_message", display);
            if (sound) {
                issued += issue(node, spaceId, alertId, "play_sound", Map.of("pattern", "alert", "repetitions", SOUND_REPETITIONS));
            }
        }
        return issued;
    }

    @Override
    public int clear(UUID spaceId, UUID alertId) {
        List<UUID> warned = jdbc.sql("""
                SELECT DISTINCT node_id FROM command WHERE origin_kind = 'system' AND origin_id = ? AND kind = 'display_message'
                """).param(alertId).query(UUID.class).list();
        int issued = 0;
        for (UUID node : warned) {
            issued += issue(node, spaceId, alertId, "clear_display", Map.of());
        }
        return issued;
    }

    /** Emite y audita la orden si el episodio aún no la tiene para ese nodo; devuelve 1 si salió una nueva. */
    private int issue(UUID node, UUID spaceId, UUID alertId, String type, Map<String, Object> params) {
        boolean done = jdbc.sql("SELECT count(*) FROM command WHERE origin_kind = 'system' AND origin_id = ? AND node_id = ? AND kind = ?")
                .param(alertId).param(node).param(type).query(Long.class).single() > 0;
        if (done) {
            return 0;
        }
        Map<String, Object> detail = new LinkedHashMap<>();
        detail.put("node_id", node);
        detail.put("type", type);
        detail.put("alert_id", alertId);
        try {
            own.executeWithoutResult(s -> {
                CommandStore.Row row = commands.issue(node, spaceId, type, json.valueToTree(params), "system", alertId);
                audit.system("command.issue", "command", row.commandId(), spaceId, detail);
            });
        } catch (DuplicateKeyException concurrent) {
            return 0;
        }
        return 1;
    }
}
