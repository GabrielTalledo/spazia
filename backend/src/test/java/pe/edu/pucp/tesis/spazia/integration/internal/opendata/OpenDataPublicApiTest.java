package pe.edu.pucp.tesis.spazia.integration.internal.opendata;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.authentication;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.request;

import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.time.LocalDate;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import pe.edu.pucp.tesis.spazia.shared.Actor;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * FE-90, ADR-0029, public-api 1.2.0: los datos abiertos se leen sin clave y con caché pública, las celdas pequeñas salen suprimidas
 * (también en CSV), el cursor recorre las filas sin repetirlas y la IP 61 en el minuto recibe 429 con {@code Retry-After}.
 */
@SpringBootTest(properties = "spazia.scheduling.poll-enabled=false")
@AutoConfigureMockMvc
class OpenDataPublicApiTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String PUBLIC = "/api/public/v1/open-data/datasets";

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcClient jdbc;

    private final String ip = "10.77." + ThreadLocalRandom.current().nextInt(256) + "." + ThreadLocalRandom.current().nextInt(256);
    private final Instant first = Instant.now().minus(2, ChronoUnit.DAYS).truncatedTo(ChronoUnit.DAYS).plus(15, ChronoUnit.HOURS);
    private final LocalDate from = LocalDate.ofInstant(first, ZoneOffset.UTC).minusDays(1);
    private final LocalDate to = from.plusDays(2);

    @Test
    @DisplayName("Sin clave: catálogo, ficha y filas con caché pública; 3 personas suprimidas y el cursor no repite filas")
    void readsWithoutKeySuppressedAndPaged() throws Exception {
        String slug = occupancyDataset();

        MockHttpServletResponse list = open(get(PUBLIC));
        assertThat(list.getStatus()).isEqualTo(200);
        assertThat(list.getHeader("Cache-Control")).isEqualTo("public, max-age=3600");
        assertThat(list.getContentAsString()).contains("\"slug\":\"" + slug + "\"");

        JsonNode card = JSON.readTree(open(get(PUBLIC + "/" + slug)).getContentAsString());
        assertThat(card.path("license").asString()).isEqualTo("CC-BY-4.0");
        assertThat(card.path("k_min").asInt()).isEqualTo(5);
        assertThat(card.path("spaces").get(0).path("name").asString()).isEqualTo("Parque abierto");
        assertThat(card.toString()).doesNotContain("space_id").doesNotContain("dataset_id");

        MockHttpServletResponse head = open(get(rows(slug) + "&limit=2"));
        assertThat(head.getStatus()).isEqualTo(200);
        JsonNode page = JSON.readTree(head.getContentAsString());
        assertThat(page.path("items")).hasSize(2);
        JsonNode suppressed = page.path("items").get(0);
        assertThat(suppressed.path("suppressed").asBoolean()).isTrue();
        assertThat(suppressed.path("value").isNull()).isTrue();
        assertThat(suppressed.path("n").isNull()).isTrue();
        assertThat(page.path("items").get(1).path("value").asDouble()).isEqualTo(12.0);
        String next = page.path("next_cursor").asString();
        assertThat(next).isNotBlank();
        assertThat(head.getHeader("Link")).contains("rel=\"next\"");

        String linked = head.getHeader("Link").substring(1, head.getHeader("Link").indexOf('>'));
        JsonNode tail = JSON.readTree(open(get(linked.substring(0, linked.indexOf("&cursor=")))
                .param("cursor", URLDecoder.decode(linked.substring(linked.indexOf("&cursor=") + 8), StandardCharsets.UTF_8)))
                .getContentAsString());
        assertThat(tail.path("items")).singleElement().satisfies(r -> {
            assertThat(r.path("period_start").asString()).isEqualTo(first.plus(2, ChronoUnit.HOURS).toString());
            assertThat(r.path("suppressed").asBoolean()).isFalse();
        });
        assertThat(tail.path("next_cursor").isNull()).isTrue();

        MockHttpServletResponse csv = open(get(rows(slug)).header("Accept", "text/csv"));
        assertThat(csv.getStatus()).isEqualTo(200);
        assertThat(csv.getContentType()).startsWith("text/csv");
        List<String> lines = csv.getContentAsString().lines().toList();
        assertThat(lines.getFirst()).isEqualTo("period_start,space,variable,value,min,max,n,suppressed");
        assertThat(lines.get(1)).isEqualTo(first + ",Parque abierto,occupancy,,,,,true");

        assertThat(open(get(rows(slug)).header("Accept", "application/xml")).getStatus()).isEqualTo(406);
        assertThat(open(get(PUBLIC + "/" + slug + "/rows?from=" + from + "&to=" + from.plusDays(400))).getStatus()).isEqualTo(400);
        assertThat(open(get(PUBLIC + "/no-existe-aun")).getStatus()).isEqualTo(404);
    }

    @Test
    @DisplayName("Límite por IP: 60 consultas en el minuto pasan; la 61 recibe 429 con Retry-After")
    void sixtyFirstRequestFromSameIpIsLimited() throws Exception {
        for (int i = 0; i < 60; i++) {
            assertThat(open(get(PUBLIC)).getStatus()).isEqualTo(200);
        }
        MockHttpServletResponse limited = open(get(PUBLIC));
        assertThat(limited.getStatus()).isEqualTo(429);
        assertThat(limited.getHeader("Retry-After")).isNotBlank();
        assertThat(JSON.readTree(limited.getContentAsString()).path("title").asString())
                .isEqualTo("Hiciste muchas consultas seguidas; intenta en un minuto");
    }

    private String rows(String slug) {
        return PUBLIC + "/" + slug + "/rows?from=" + from + "&to=" + to;
    }

    /** Consulta anónima desde la IP de esta prueba: sin clave, sin sesión. */
    private MockHttpServletResponse open(MockHttpServletRequestBuilder req) throws Exception {
        return mvc.perform(req.with(r -> {
            r.setRemoteAddr(ip);
            return r;
        })).andReturn().getResponse();
    }

    private String occupancyDataset() throws Exception {
        UUID admin = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status)
                VALUES (:id, 'test', :id::text, :mail, 'Persona', '#445566', 'admin', 'active')
                """).param("id", admin).param("mail", admin + "@example.test").update();
        UUID space = UUID.randomUUID();
        jdbc.sql("""
                INSERT INTO space (space_id, name, slug, kind, capacity, opening_hours, color, public_data_enabled, status)
                VALUES (:s, 'Parque abierto', :slug, 'park', 40, '{}'::jsonb, '#112233', true, 'active')
                """).param("s", space).param("slug", space.toString().replace("-", "").substring(0, 10)).update();
        UUID zone = UUID.randomUUID();
        jdbc.sql("INSERT INTO zone (zone_id, space_id, name, version, polygon_px, active) VALUES (?, ?, 'Zona', 1, '[]'::jsonb, true)")
                .param(zone).param(space).update();
        int[] people = {3, 12, 0};
        for (int h = 0; h < people.length; h++) {
            jdbc.sql("INSERT INTO occupancy_hour (space_id, zone_id, hour, mean, max, n_valid, n_expected) VALUES (?, ?, ?, ?, ?, 60, 60)")
                    .param(space).param(zone).param(OffsetDateTime.ofInstant(first.plus(h, ChronoUnit.HOURS), ZoneOffset.UTC))
                    .param(people[h]).param(people[h]).update();
        }
        MockHttpServletResponse created = admin(admin, HttpMethod.POST, "/api/v1/open-data/datasets", """
                {"slug":"d-%s","title":"Aforo del parque","kind":"occupancy","granularity":"hour","space_ids":["%s"],"k_min":5,"from":"%s"}
                """.formatted(UUID.randomUUID(), space, from));
        assertThat(created.getStatus()).isEqualTo(201);
        JsonNode body = JSON.readTree(created.getContentAsString());
        assertThat(admin(admin, HttpMethod.PATCH, "/api/v1/open-data/datasets/" + body.path("dataset_id").asString(),
                "{\"status\":\"published\"}").getStatus()).isEqualTo(200);
        return body.path("slug").asString();
    }

    private MockHttpServletResponse admin(UUID admin, HttpMethod method, String path, String body) throws Exception {
        var caller = authentication(new UsernamePasswordAuthenticationToken(new Actor(admin, "admin"), null,
                List.of(new SimpleGrantedAuthority("ROLE_admin"))));
        return mvc.perform(request(method, path).with(caller).header("Origin", "http://localhost:5173")
                .header("X-CSRF-Token", "t").contentType(MediaType.APPLICATION_JSON).content(body)).andReturn().getResponse();
    }
}
