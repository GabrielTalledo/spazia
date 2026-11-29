package pe.edu.pucp.tesis.spazia.reporting.internal.opendata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import java.lang.reflect.RecordComponent;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.test.web.servlet.MockMvc;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import tools.jackson.databind.json.JsonMapper;

/**
 * FE-90, SPEC-030 R17 y R18: ninguna fila sale con detalle menor que 1 h, las celdas con menos de k personas o de k minutos salen
 * suprimidas y la fila no tiene campos personales ni identificadores.
 */
@SpringBootTest(properties = "spazia.scheduling.poll-enabled=false")
@AutoConfigureMockMvc
class OpenDatasetRowsTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String DATASETS = "/api/v1/open-data/datasets";

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;
    @Autowired
    OpenDatasetRows rows;

    private final Instant first = Instant.now().minus(2, ChronoUnit.DAYS).truncatedTo(ChronoUnit.DAYS).plus(15, ChronoUnit.HOURS);
    private final LocalDate from = LocalDate.ofInstant(first, ZoneOffset.UTC).minusDays(1);
    private final LocalDate to = from.plusDays(2);

    @Test
    @DisplayName("Aforo: 3 personas se suprime, 12 y 0 se publican; menor que 1 h o k menor que 5 no se admite")
    void smallOccupancyCellsAreSuppressed() throws Exception {
        UUID admin = admin();
        UUID space = space();
        UUID zone = UUID.randomUUID();
        jdbc.sql("INSERT INTO zone (zone_id, space_id, name, version, polygon_px, active) VALUES (?, ?, 'Zona', 1, '[]'::jsonb, true)")
                .param(zone).param(space).update();
        occupancy(space, zone, 0, 3);
        occupancy(space, zone, 1, 12);
        occupancy(space, zone, 2, 0);
        assertThat(create(admin, space, "occupancy", "15min", 5).getStatus()).isEqualTo(400);
        assertThat(create(admin, space, "occupancy", "hour", 3).getStatus()).isEqualTo(400);
        String slug = published(admin, create(admin, space, "occupancy", "hour", 5));

        List<OpenDatasetRows.Row> items = rows.page(slug, from, to, null, 100).orElseThrow().items();

        assertThat(items).extracting(OpenDatasetRows.Row::periodStart)
                .containsExactly(first, first.plus(1, ChronoUnit.HOURS), first.plus(2, ChronoUnit.HOURS));
        assertThat(items).extracting(OpenDatasetRows.Row::suppressed).containsExactly(true, false, false);
        assertThat(items.get(0)).extracting(OpenDatasetRows.Row::value, OpenDatasetRows.Row::min, OpenDatasetRows.Row::max,
                OpenDatasetRows.Row::n).containsOnlyNulls();
        assertThat(items).extracting(OpenDatasetRows.Row::value).containsExactly(null, 12.0, 0.0);
        assertThat(Arrays.stream(OpenDatasetRows.Row.class.getRecordComponents()).map(RecordComponent::getName))
                .containsExactly("periodStart", "space", "variable", "value", "min", "max", "n", "suppressed");
        assertThat(create(admin, space, "occupancy", "day", 5).getStatus()).isEqualTo(422);
    }

    @Test
    @DisplayName("Ambiente: cuentan los minutos con dato, no las muestras de la hora; la página siguiente no repite filas")
    void environmentCellsNeedKMinutesOfData() throws Exception {
        UUID admin = admin();
        UUID space = space();
        jdbc.sql("INSERT INTO space_variable (space_id, variable_id, enabled) VALUES (?, 1, true)").param(space).update();
        reading(space, 0, 4);
        reading(space, 1, 5);
        String slug = published(admin, create(admin, space, "environment", "hour", 5));

        OpenDatasetRows.Result head = rows.page(slug, from, to, null, 1).orElseThrow();
        OpenDatasetRows.Result tail = rows.page(slug, from, to, head.next(), 1).orElseThrow();

        assertThat(head.items()).singleElement().satisfies(r -> {
            assertThat(r.suppressed()).isTrue();
            assertThat(r.value()).isNull();
            assertThat(r.n()).isNull();
        });
        assertThat(tail.items()).singleElement().satisfies(r -> {
            assertThat(r.periodStart()).isEqualTo(first.plus(1, ChronoUnit.HOURS));
            assertThat(r.suppressed()).isFalse();
            assertThat(r.value()).isEqualTo(21.5);
            assertThat(r.n()).isEqualTo(5);
        });
        assertThat(tail.next()).isNull();
    }

    /** Hora con 40 muestras repartidas en {@code minutes} minutos con dato. */
    private void reading(UUID space, int hour, int minutes) {
        Instant start = first.plus(hour, ChronoUnit.HOURS);
        jdbc.sql("INSERT INTO reading_hour (space_id, variable_id, hour, sum, min, max, mean, n) VALUES (?, 1, ?, 860, 20, 23, 21.5, 40)")
                .param(space).param(utc(start)).update();
        for (int m = 0; m < minutes; m++) {
            jdbc.sql("""
                            INSERT INTO reading_minute (space_id, variable_id, ts, mean, min, max, n, node_id, msg_id)
                            VALUES (?, 1, ?, 21.5, 20, 23, 8, ?, ?)""")
                    .param(space).param(utc(start.plus(m, ChronoUnit.MINUTES))).param(UUID.randomUUID()).param(UUID.randomUUID())
                    .update();
        }
    }

    private void occupancy(UUID space, UUID zone, int hour, int people) {
        jdbc.sql("INSERT INTO occupancy_hour (space_id, zone_id, hour, mean, max, n_valid, n_expected) VALUES (?, ?, ?, ?, ?, 60, 60)")
                .param(space).param(zone).param(utc(first.plus(hour, ChronoUnit.HOURS))).param(people).param(people).update();
    }

    private MockHttpServletResponse create(UUID admin, UUID space, String kind, String granularity, int k) throws Exception {
        String variables = "environment".equals(kind) ? "\"variables\":[\"temperature\"]," : "";
        return send(admin, HttpMethod.POST, DATASETS, """
                {"slug":"d-%s","title":"Datos del parque","kind":"%s","granularity":"%s",%s"space_ids":["%s"],"k_min":%d,"from":"%s"}
                """.formatted(UUID.randomUUID(), kind, granularity, variables, space, k, from));
    }

    private String published(UUID admin, MockHttpServletResponse created) throws Exception {
        assertThat(created.getStatus()).isEqualTo(201);
        var body = JSON.readTree(created.getContentAsString());
        MockHttpServletResponse patched = send(admin, HttpMethod.PATCH, DATASETS + "/" + body.path("dataset_id").asString(),
                "{\"status\":\"published\"}");
        assertThat(patched.getStatus()).isEqualTo(200);
        return body.path("slug").asString();
    }

    private MockHttpServletResponse send(UUID admin, HttpMethod method, String path, String body) throws Exception {
        var caller = authentication(new UsernamePasswordAuthenticationToken(new Actor(admin, "admin"), null,
                List.of(new SimpleGrantedAuthority("ROLE_admin"))));
        return mvc.perform(request(method, path).with(caller).header("Origin", "http://localhost:5173")
                .header("X-CSRF-Token", "t").contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse();
    }

    private UUID admin() {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:id, 'test', :id::text, :mail, 'Persona', '#445566', 'admin', 'active')
                """).param("id", id).param("mail", id + "@example.test").update();
        return id;
    }

    private UUID space() {
        UUID id = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO space (space_id, name, slug, kind, capacity, opening_hours, color, public_data_enabled, status)
                VALUES (:s, 'Parque', :slug, 'park', 40, '{}'::jsonb, '#112233', true, 'active')
                """).param("s", id).param("slug", id.toString().replace("-", "").substring(0, 10)).update();
        return id;
    }

    private static OffsetDateTime utc(Instant t) {
        return OffsetDateTime.ofInstant(t, ZoneOffset.UTC);
    }
}
