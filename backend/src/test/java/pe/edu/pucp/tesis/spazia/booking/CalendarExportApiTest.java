package pe.edu.pucp.tesis.spazia.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * FE-11 (SPEC-025 R19–R20, SD-18, INV-05) y R21: el iCalendar es RFC 5545 válido y solo trae lo propio o lo público; el calendario del
 * espacio muestra las reservas ajenas como ocupadas, sin titular, y rechaza rangos de más de 62 días.
 */
@SpringBootTest(properties = "spazia.scheduling.poll-enabled=false")
@AutoConfigureMockMvc
class CalendarExportApiTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();

    @Autowired
    MockMvc mvc;

    @Autowired
    JdbcClient jdbc;

    private String reserve(UUID space, UUID user, Instant from) throws Exception {
        MockHttpServletResponse r = mvc.perform(post("/api/v1/spaces/{s}/reservations", space).with(BookingFixture.as(user, "user"))
                .header("Origin", BookingFixture.ORIGIN).header("X-CSRF-Token", "t").contentType(MediaType.APPLICATION_JSON)
                .content(BookingFixture.body(from, from.plusSeconds(3600), 1))).andReturn().getResponse();
        assertThat(r.getStatus()).isEqualTo(201);
        return JSON.readTree(r.getContentAsString()).path("reservation_id").asString();
    }

    private MockHttpServletResponse fetch(String path, UUID user, Object... vars) throws Exception {
        return mvc.perform(get(path, vars).with(BookingFixture.as(user, "user"))).andReturn().getResponse();
    }

    /**
     * Analizador mínimo de RFC 5545 §3.1–3.6: CRLF, líneas de ≤ 75 octetos, continuación con espacio, componentes balanceados y
     * propiedades obligatorias de VCALENDAR (VERSION, PRODID) y VEVENT (UID, DTSTAMP, DTSTART). Devuelve las líneas desplegadas.
     */
    private static List<String> parse(String text) {
        assertThat(text).endsWith("\r\n");
        assertThat(text.replace("\r\n", "")).doesNotContain("\n").doesNotContain("\r");
        List<String> lines = new ArrayList<>();
        for (String raw : text.split("\r\n")) {
            assertThat(raw.getBytes(StandardCharsets.UTF_8).length).as(raw).isLessThanOrEqualTo(75);
            if (raw.startsWith(" ") || raw.startsWith("\t")) {
                assertThat(lines).isNotEmpty();
                lines.set(lines.size() - 1, lines.getLast() + raw.substring(1));
            } else {
                lines.add(raw);
            }
        }
        Deque<String> open = new ArrayDeque<>();
        List<String> props = new ArrayList<>();
        for (String line : lines) {
            assertThat(line).matches("[A-Z][A-Z0-9-]*(;[^:]*)?:.*");
            String name = line.substring(0, line.indexOf(':')).split(";")[0];
            String value = line.substring(line.indexOf(':') + 1);
            if ("BEGIN".equals(name)) {
                open.push(value);
                props = new ArrayList<>();
            } else if ("END".equals(name)) {
                assertThat(open.pop()).isEqualTo(value);
                if ("VEVENT".equals(value)) {
                    assertThat(props).contains("UID", "DTSTAMP", "DTSTART");
                }
            } else {
                props.add(name);
            }
        }
        assertThat(open).isEmpty();
        assertThat(lines.getFirst()).isEqualTo("BEGIN:VCALENDAR");
        assertThat(lines).contains("VERSION:2.0").anyMatch(l -> l.startsWith("PRODID:")).contains("TZID:America/Lima");
        return lines;
    }

    @Test
    @DisplayName("R19–R20: el .ics propio es RFC 5545 y no trae datos ajenos; el del espacio trae el evento público y el cierre")
    void icalendarIsValidAndScoped() throws Exception {
        BookingFixture fx = new BookingFixture(jdbc);
        UUID space = fx.space(30);
        UUID ana = fx.person("user");
        UUID luis = fx.person("user");
        String mine = reserve(space, ana, BookingFixture.at(2, 10));
        String theirs = reserve(space, luis, BookingFixture.at(2, 12));
        UUID publicEvent = fx.event(space, BookingFixture.at(3, 10), BookingFixture.at(3, 11), 10, 0);
        UUID privateEvent = fx.event(space, BookingFixture.at(3, 12), BookingFixture.at(3, 13), 10, 0);
        jdbc.sql("UPDATE event SET is_public = false, title = 'Reunión interna' WHERE event_id = ?").param(privateEvent).update();
        UUID closure = fx.closure(space, BookingFixture.at(4, 10), BookingFixture.at(4, 11));

        MockHttpServletResponse own = fetch("/api/v1/me/reservations.ics", ana);
        assertThat(own.getContentType()).startsWith("text/calendar");
        List<String> ownLines = parse(own.getContentAsString(StandardCharsets.UTF_8));
        assertThat(ownLines).contains("UID:" + mine + "@spazia").noneMatch(l -> l.contains(theirs));
        assertThat(ownLines).anyMatch(l -> l.startsWith("DTSTART;TZID=America/Lima:"));

        List<String> spaceLines = parse(fetch("/api/v1/spaces/{s}/events.ics", ana, space).getContentAsString(StandardCharsets.UTF_8));
        assertThat(spaceLines).contains("UID:" + publicEvent + "@spazia", "UID:" + closure + "@spazia")
                .noneMatch(l -> l.contains(privateEvent.toString()) || l.contains("Reunión interna"))
                .noneMatch(l -> l.contains(mine) || l.contains(theirs));
    }

    @Test
    @DisplayName("R21: la reserva ajena sale como ocupada sin titular, la propia con su id; 63 días dan 400 range_too_long")
    void spaceCalendarHidesOthersAndBoundsTheRange() throws Exception {
        BookingFixture fx = new BookingFixture(jdbc);
        UUID space = fx.space(30);
        UUID ana = fx.person("user");
        UUID luis = fx.person("user");
        String mine = reserve(space, ana, BookingFixture.at(2, 10));
        reserve(space, luis, BookingFixture.at(2, 12));
        Instant from = BookingFixture.at(1, 0);

        JsonNode calendar = JSON.readTree(fetch("/api/v1/spaces/{s}/calendar?from={a}&to={b}", ana, space, from,
                from.plusSeconds(7 * 86400L)).getContentAsString());
        List<JsonNode> items = new ArrayList<>();
        calendar.path("items").forEach(items::add);
        assertThat(items).hasSize(2);
        assertThat(items).filteredOn(i -> i.path("mine").asBoolean()).singleElement()
                .satisfies(i -> assertThat(i.path("reservation_id").asString()).isEqualTo(mine));
        assertThat(items).filteredOn(i -> !i.path("mine").asBoolean()).singleElement().satisfies(i -> {
            assertThat(i.path("busy").asBoolean()).isTrue();
            assertThat(i.path("reservation_id").isNull()).isTrue();
        });

        MockHttpServletResponse tooLong = fetch("/api/v1/spaces/{s}/calendar?from={a}&to={b}", ana, space, from,
                from.plusSeconds(63 * 86400L));
        assertThat(tooLong.getStatus()).isEqualTo(400);
        assertThat(JSON.readTree(tooLong.getContentAsString()).path("code").asString()).isEqualTo("range_too_long");
    }
}
