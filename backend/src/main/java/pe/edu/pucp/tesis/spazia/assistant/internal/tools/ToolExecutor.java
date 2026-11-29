package pe.edu.pucp.tesis.spazia.assistant.internal.tools;

import java.security.SecureRandom;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.assistant.internal.guard.FreeText;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ModelPort;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import tools.jackson.core.type.TypeReference;
import tools.jackson.databind.json.JsonMapper;

/**
 * Ejecuta herramientas con la autorización del usuario en cada llamada y guarda el resultado con un identificador ligado a quien lo
 * pidió (FE-74, SPEC-019 R2 a R5; capa 3 de las barreras). Sin SQL sobre tablas de otros módulos.
 */
@Component
public class ToolExecutor {

    public static final Duration RESULT_TTL = Duration.ofDays(30);
    private static final Logger LOG = LoggerFactory.getLogger(ToolExecutor.class);
    private static final SecureRandom RANDOM = new SecureRandom();

    /**
     * Quién pide, en qué conversación y pregunta (nulas en consultas guiadas) y el espacio del turno, que completa la entrada cuando el
     * modelo omite el espacio (catálogo v2, CAMBIO-008); nulo si el turno no tiene espacio.
     */
    public record Context(UUID userId, String role, UUID conversationId, UUID questionId, UUID spaceId) {
        public Context(UUID userId, String role, UUID conversationId, UUID questionId) {
            this(userId, role, conversationId, questionId, null);
        }
    }

    /**
     * {@code error} es nulo si hubo resultado; {@code message} es la causa en lenguaje humano cuando el servidor la conoce (o nulo) y
     * {@code blocked} marca un rechazo de autorización.
     */
    public record Outcome(String resultId, String tool, Map<String, Object> data, String error, String message, boolean blocked,
                          Instant at) {
        public boolean ok() {
            return error == null;
        }
    }

    private final ToolCatalog catalog;
    private final ChartCatalog charts;
    private final ToolRunners runners;
    private final SpaceAccessPolicy policy;
    private final JdbcClient jdbc;
    private final JsonMapper mapper;
    private final Clock clock;
    private ProposalPort proposals;

    ToolExecutor(ToolCatalog catalog, ChartCatalog charts, ToolRunners runners, SpaceAccessPolicy policy, JdbcClient jdbc, JsonMapper mapper,
            Clock clock) {
        this.catalog = catalog;
        this.charts = charts;
        this.runners = runners;
        this.policy = policy;
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.clock = clock;
    }

    /** Herramientas que solo proponen (SPEC-028); sin el bean, no existen. */
    @org.springframework.beans.factory.annotation.Autowired(required = false)
    void proposals(ProposalPort proposals) {
        this.proposals = proposals;
    }

    /**
     * Catálogo que se ofrece al modelo en un paso: consultas del rol más las de propuesta; sin {@code withHeld}, se retiran T-20 a T-24
     * porque el turno ya ingirió texto libre de herramientas (SPEC-028 R18).
     */
    public List<ModelPort.ToolDefinition> definitions(String role, boolean withHeld) {
        List<ModelPort.ToolDefinition> all = new ArrayList<>(catalog.definitions(role));
        if (proposals != null) {
            all.addAll(proposals.definitions(role));
        }
        if (!withHeld) {
            all.removeIf(d -> ProposalPort.HELD.contains(d.name()));
        }
        return all;
    }

    public Outcome execute(Context ctx, String name, Map<String, Object> modelInput) {
        if (proposals != null && proposals.handles(name)) {
            ProposalPort.Result r = proposals.propose(ctx, name, modelInput == null ? Map.of() : modelInput);
            return r.error() != null ? failure(name, r.error(), r.message(), r.blocked()) : store(ctx, name, List.of(r.spaceId()), r.data());
        }
        ToolCatalog.Tool tool = catalog.byName(name).orElse(null);
        if (tool == null || !tool.roles().contains(ctx.role())) {
            return failure(name, "unauthorized", true);
        }
        Map<String, Object> input = withTurnSpace(tool, modelInput, ctx.spaceId());
        if (!SchemaCheck.valid(tool.inputSchema(), input)) {
            return failure(name, "invalid_input", false);
        }
        List<UUID> spaces = new ArrayList<>();
        if (input.get("space_id") instanceof String id) {
            spaces.add(UUID.fromString(id));
        }
        if (input.get("space_ids") instanceof List<?> ids) {
            ids.forEach(id -> spaces.add(UUID.fromString((String) id)));
        }
        if (spaces.isEmpty() && scoped(tool)) {
            return failure(name, "invalid_input", false);
        }
        if (!spaces.stream().allMatch(s -> visible(s, tool.roles()))) {
            return failure(name, "out_of_scope", true);
        }
        try {
            return name.equals("render_chart") ? renderChart(ctx, input)
                    : store(ctx, name, spaces, FreeText.sanitize(runners.run(name, input, ctx.userId(), ctx.role())));
        } catch (IllegalArgumentException e) {
            return failure(name, "invalid_input", false);
        } catch (RuntimeException e) {
            // La consulta guiada la devuelve como 500: queda la traza, sin el mensaje, que puede citar datos de la persona.
            RuntimeException trace = new RuntimeException(e.getClass().getName());
            trace.setStackTrace(e.getStackTrace());
            LOG.error("La herramienta {} falló", name, trace);
            return failure(name, "tool_failed", false);
        }
    }

    /**
     * Completa {@code space_id} o {@code space_ids} con el espacio del turno si el modelo los omitió: el modelo no copia identificadores
     * (CAMBIO-008). Lo que el modelo sí envía se respeta y se revalida igual por rol y espacio.
     */
    static Map<String, Object> withTurnSpace(ToolCatalog.Tool tool, Map<String, Object> input, UUID turnSpace) {
        if (turnSpace == null || input == null || !(tool.inputSchema().get("properties") instanceof Map<?, ?> properties)) {
            return input;
        }
        Map<String, Object> completed = new LinkedHashMap<>(input);
        if (properties.containsKey("space_id") && !input.containsKey("space_id")) {
            completed.put("space_id", turnSpace.toString());
        }
        if (properties.containsKey("space_ids") && !input.containsKey("space_ids")) {
            completed.put("space_ids", List.of(turnSpace.toString()));
        }
        return completed;
    }

    /** La herramienta opera sobre un espacio; sin espacio del modelo ni del turno no se ejecuta. */
    private static boolean scoped(ToolCatalog.Tool tool) {
        return tool.inputSchema().get("properties") instanceof Map<?, ?> p && (p.containsKey("space_id") || p.containsKey("space_ids"));
    }

    private boolean visible(UUID space, Set<String> roles) {
        return policy.check(space, roles) == SpaceAccessPolicy.Decision.ALLOWED;
    }

    /** Resultado propio, de la misma conversación y con alcance todavía vigente, sin los datos auxiliares de graficado. */
    public Optional<Map<String, Object>> owned(Context ctx, String resultId) {
        return source(ctx, resultId).map(s -> withoutChartData(s.data()));
    }

    /** Resultado propio con su herramienta de origen y datos completos (R2: ajeno, de otra conversación o vencido → vacío). */
    Optional<ChartCatalog.Source> source(Context ctx, String resultId) {
        return jdbc.sql("""
                        SELECT tool, data::text, array_to_string(space_ids, ',') FROM ai_tool_result
                        WHERE result_id = ? AND app_user_id = ? AND ai_conversation_id IS NOT DISTINCT FROM ? AND expires_at > ?""")
                .param(resultId).param(ctx.userId()).param(new org.springframework.jdbc.core.SqlParameterValue(Types.OTHER, ctx.conversationId()))
                .param(Timestamp.from(clock.instant()))
                .query((rs, i) -> new String[] {rs.getString(1), rs.getString(2), rs.getString(3)}).optional()
                .filter(row -> row[2] == null || row[2].isEmpty() || java.util.Arrays.stream(row[2].split(","))
                        .allMatch(s -> visible(UUID.fromString(s), Set.of("user", "operator", "admin"))))
                .map(row -> new ChartCatalog.Source(resultId, row[0], mapper.readValue(row[1], new TypeReference<Map<String, Object>>() {
                })));
    }

    /** Gráfico declarativo desde 1 a 4 resultados propios (T-19, SPEC-020 R1 y R2); el modelo solo elige resultados y tipo. */
    private Outcome renderChart(Context ctx, Map<String, Object> input) {
        List<String> ids = ((List<?>) input.get("result_ids")).stream().map(String::valueOf).distinct().toList();
        List<ChartCatalog.Source> sources = new ArrayList<>();
        List<UUID> spaces = new ArrayList<>();
        for (String id : ids) {
            ChartCatalog.Source source = source(ctx, id).orElse(null);
            if (source == null) {
                return failure("render_chart", "result_not_found", false);
            }
            if (source.data().get("space_id") instanceof String s) {
                spaces.add(UUID.fromString(s));
            }
            sources.add(source);
        }
        ChartCatalog.Built built = charts.build((String) input.get("chart_type"), sources);
        if (built.error() != null) {
            return failure("render_chart", built.error(), false);
        }
        return store(ctx, "render_chart", spaces, built.spec());
    }

    private static Map<String, Object> withoutChartData(Map<String, Object> data) {
        Map<String, Object> visible = new LinkedHashMap<>(data);
        visible.remove(Charts.CHART_DATA);
        return visible;
    }

    @SuppressWarnings("unchecked")
    private Outcome store(Context ctx, String tool, List<UUID> spaces, Object data) {
        String id = "r_" + Long.toString(RANDOM.nextLong() >>> 1, 36);
        Instant now = clock.instant();
        String json = mapper.writeValueAsString(data);
        jdbc.sql("""
                        INSERT INTO ai_tool_result (result_id, app_user_id, ai_conversation_id, ai_question_id, tool, space_ids, data,
                                                    created_at, expires_at)
                        VALUES (?, ?, ?, ?, ?, string_to_array(?, ',')::uuid[], ?::jsonb, ?, ?)""")
                .param(id).param(ctx.userId()).param(new org.springframework.jdbc.core.SqlParameterValue(Types.OTHER, ctx.conversationId())).param(new org.springframework.jdbc.core.SqlParameterValue(Types.OTHER, ctx.questionId())).param(tool)
                .param(String.join(",", spaces.stream().map(UUID::toString).distinct().toList())).param(json)
                .param(Timestamp.from(now)).param(Timestamp.from(now.plus(RESULT_TTL))).update();
        Map<String, Object> stored = withoutChartData(mapper.readValue(json, new TypeReference<Map<String, Object>>() {
        }));
        return new Outcome(id, tool, stored, null, null, false, now);
    }

    private Outcome failure(String tool, String error, boolean blocked) {
        return failure(tool, error, null, blocked);
    }

    private Outcome failure(String tool, String error, String message, boolean blocked) {
        return new Outcome(null, tool, Map.of(), error, message, blocked, clock.instant());
    }
}
