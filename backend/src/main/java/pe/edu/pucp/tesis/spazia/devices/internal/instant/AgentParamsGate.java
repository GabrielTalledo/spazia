package pe.edu.pucp.tesis.spazia.devices.internal.instant;

import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Parámetros del conteo según el agente que corre en el nodo (ADR-0024): resuelve en {@code agent_release} el esquema que el nodo
 * declara por versión y huella, lo copia como caché en {@code node} y devuelve las violaciones del bloque {@code vision}.
 */
@Component
public class AgentParamsGate {

    /** {@code unresolved}: el nodo declara un esquema que la plataforma no tiene registrado con esa huella. */
    public record Result(boolean unresolved, List<AgentParamsCheck.Violation> violations) {
    }

    private final JdbcClient jdbc;
    private final JsonMapper json;

    AgentParamsGate(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    /** Sin bloque {@code vision} o sin referencia reportada no hay nada que añadir al contrato de configuración. */
    public Result check(UUID nodeId, JsonNode reported, JsonNode vision) {
        JsonNode ref = reported == null ? null : reported.get("agent_params_schema_ref");
        if (vision == null || ref == null || !ref.isObject()) {
            return new Result(false, List.of());
        }
        Optional<String> schema = jdbc.sql("""
                SELECT params_schema::text FROM agent_release
                 WHERE version = :version AND params_schema_sha256 = :sha
                """).param("version", ref.path("version").asString("")).param("sha", ref.path("sha256").asString(""))
                .query(String.class).optional();
        if (schema.isEmpty()) {
            return new Result(true, List.of());
        }
        jdbc.sql("UPDATE node SET agent_params_schema = CAST(:schema AS jsonb) WHERE node_id = :node")
                .param("schema", schema.get()).param("node", nodeId).update();
        return new Result(false, AgentParamsCheck.validate(vision, json.readTree(schema.get())));
    }
}
