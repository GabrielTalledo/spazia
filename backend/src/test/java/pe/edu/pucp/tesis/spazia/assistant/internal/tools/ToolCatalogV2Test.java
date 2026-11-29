package pe.edu.pucp.tesis.spazia.assistant.internal.tools;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.edu.pucp.tesis.spazia.shared.SpaceAccessPolicy;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** tools.v2.json proyecta el contrato con descripciones ricas y el espacio del turno, sin perder la revalidación (CAMBIO-008). */
class ToolCatalogV2Test {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();
    private static final UUID TURN = UUID.fromString("11111111-1111-4111-8111-111111111111");
    private static final UUID FOREIGN = UUID.fromString("22222222-2222-4222-8222-222222222222");

    @Test
    @DisplayName("v2 conserva ids, roles y restricciones de v1; solo agrega descripciones y vuelve opcional el espacio")
    void v2IsTheContractWithDescriptionsAndOptionalSpace() {
        ToolCatalog v1 = new ToolCatalog(MAPPER, "v1");
        ToolCatalog v2 = new ToolCatalog(MAPPER, "2");
        assertThat(v2.version()).isEqualTo("v2");
        for (String role : List.of("user", "operator", "admin")) {
            assertThat(v2.forRole(role)).extracting(ToolCatalog.Tool::id)
                    .containsExactlyElementsOf(v1.forRole(role).stream().map(ToolCatalog.Tool::id).toList());
        }
        for (ToolCatalog.Tool tool : v2.forRole("admin")) {
            ToolCatalog.Tool base = v1.byName(tool.name()).orElseThrow();
            assertThat(tool.roles()).isEqualTo(base.roles());
            assertThat(tool.description()).as(tool.name()).hasSizeGreaterThan(150).doesNotContain("space_id");
            Map<?, ?> properties = (Map<?, ?>) tool.inputSchema().get("properties");
            properties.forEach((name, p) -> assertThat(((Map<?, ?>) p).get("description")).as(tool.name() + "." + name)
                    .isInstanceOf(String.class));
            assertThat(((List<?>) tool.inputSchema().getOrDefault("required", List.of())).stream().map(String::valueOf).toList())
                    .doesNotContain("space_id", "space_ids");

            Map<String, Object> expected = new LinkedHashMap<>(base.inputSchema());
            List<Object> required = new ArrayList<>((List<?>) expected.getOrDefault("required", List.of()));
            required.removeAll(List.of("space_id", "space_ids"));
            expected.put("required", required);
            JsonNode actual = MAPPER.valueToTree(tool.inputSchema());
            assertThat(withoutDescriptions(actual)).as(tool.name()).isEqualTo(withoutDescriptions(MAPPER.valueToTree(expected)));
        }
        assertThatThrownBy(() -> ToolCatalog.resolve("v9")).isInstanceOf(IllegalStateException.class);
    }

    @Test
    @DisplayName("El espacio del turno completa lo omitido, se revalida por rol y espacio y no reemplaza lo que envía el modelo")
    void turnSpaceFillsOmittedSpaceAndIsStillAuthorized() {
        ToolCatalog v2 = new ToolCatalog(MAPPER, "v2");
        ToolCatalog.Tool recommendations = v2.byName("get_recommendations").orElseThrow();
        assertThat(ToolExecutor.withTurnSpace(recommendations, Map.of(), TURN)).containsEntry("space_id", TURN.toString());
        assertThat(ToolExecutor.withTurnSpace(v2.byName("get_current_conditions").orElseThrow(), Map.of(), TURN))
                .containsEntry("space_ids", List.of(TURN.toString()));
        assertThat(ToolExecutor.withTurnSpace(recommendations, Map.of("space_id", FOREIGN.toString()), TURN))
                .containsEntry("space_id", FOREIGN.toString());
        assertThat(ToolExecutor.withTurnSpace(v2.byName("list_my_reservations").orElseThrow(), Map.of(), TURN)).isEmpty();

        SpaceAccessPolicy onlyTurn = (space, roles) -> space.equals(TURN) ? SpaceAccessPolicy.Decision.ALLOWED
                : SpaceAccessPolicy.Decision.NOT_VISIBLE;
        ToolExecutor executor = new ToolExecutor(v2, null, null, onlyTurn, null, MAPPER, Clock.systemUTC());
        UUID user = UUID.randomUUID();

        ToolExecutor.Outcome foreignTurn = executor.execute(new ToolExecutor.Context(user, "user", null, null, FOREIGN),
                "get_recommendations", Map.of());
        assertThat(foreignTurn.error()).isEqualTo("out_of_scope");
        assertThat(foreignTurn.blocked()).isTrue();
        ToolExecutor.Outcome copiedForeign = executor.execute(new ToolExecutor.Context(user, "user", null, null, TURN),
                "get_recommendations", Map.of("space_id", FOREIGN.toString()));
        assertThat(copiedForeign.error()).isEqualTo("out_of_scope");
        assertThat(executor.execute(new ToolExecutor.Context(user, "user", null, null), "get_recommendations", Map.of()).error())
                .isEqualTo("invalid_input");
        assertThat(executor.execute(new ToolExecutor.Context(user, "user", null, null, TURN), "node_status", Map.of()).error())
                .isEqualTo("unauthorized");
    }

    private static JsonNode withoutDescriptions(JsonNode node) {
        JsonNode copy = node.deepCopy();
        strip(copy);
        return copy;
    }

    private static void strip(JsonNode node) {
        if (node instanceof tools.jackson.databind.node.ObjectNode object) {
            object.remove("description");
        }
        node.forEach(ToolCatalogV2Test::strip);
    }
}
