package pe.edu.pucp.tesis.spazia.shared.schema;

import static org.assertj.core.api.Assertions.assertThat;
import static pe.edu.pucp.tesis.spazia.shared.schema.Fx.count;
import static pe.edu.pucp.tesis.spazia.shared.schema.Fx.run;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.edu.pucp.tesis.support.TestDatabase;

/**
 * SPEC-001 R10 (AP-01, 03, 04, 06, 07, 08, 16) sobre el juego sintético: 357 120 filas de reading_minute (31 días, 8 variables, 1 espacio)
 * y al menos 10^4 filas en las demás tablas del AP, con 95 % de órdenes en estado final; ANALYZE y planificador por defecto.
 */
class ExplainApSchemaTest {

    private static final Path DATA_MODEL = Path.of("..", "docs", "architecture", "data-model.md");
    private static final String SPACE1 = "md5('space1')::uuid";
    private static Connection c;
    private static String space;
    private static String node;
    private static String pendingNode;
    private static Instant now;
    private static final List<String> REPORT = new ArrayList<>();

    @BeforeAll
    static void seed() throws Exception {
        c = TestDatabase.isolated().owner();
        run(c, "INSERT INTO variable_catalog (variable_id, code, unit, valid_min, valid_max, precision, categories, source) "
                + "SELECT v, 'extra_' || v, 'u', 0, 100, 1, '[]'::jsonb, 'sensor' FROM generate_series(5, 8) v");
        run(c, "INSERT INTO space (space_id, name, slug, kind, capacity, opening_hours, color, public_data_enabled, status) "
                + "SELECT md5('space' || g)::uuid, 'Espacio ' || g, substr(md5('slug' || g), 1, 10), 'court', 20, '{}'::jsonb, '#112233', false, 'active' "
                + "FROM generate_series(1, 1250) g");
        run(c, "INSERT INTO space_variable (space_id, variable_id, enabled) SELECT md5('space' || g)::uuid, v, true "
                + "FROM generate_series(1, 1250) g, generate_series(1, 8) v");
        run(c, "INSERT INTO space_state (space_id, variable_id, value, ts) SELECT md5('space' || g)::uuid, v, 21, now() "
                + "FROM generate_series(1, 1250) g, generate_series(1, 8) v");
        run(c, "INSERT INTO node (node_id, thing_name, hardware_model, has_camera, is_emulated, status, agent_version, config_version) "
                + "SELECT md5('node' || g)::uuid, md5('node' || g)::uuid::text, 'rpi5', false, true, 'active', '1', 1 FROM generate_series(1, 1250) g");
        run(c, "INSERT INTO reading_minute (space_id, variable_id, ts, mean, min, max, n, node_id, msg_id) "
                + "SELECT " + SPACE1 + ", v, date_trunc('minute', now()) - m * interval '1 minute', 20 + (m % 10), 19, 31, 1, md5('node1')::uuid, gen_random_uuid() "
                + "FROM generate_series(1, 8) v, generate_series(0, 44639) m");
        run(c, "INSERT INTO reading_hour (space_id, variable_id, hour, sum, min, max, mean, n) "
                + "SELECT s.id, v, date_trunc('hour', now()) - h * interval '1 hour', 1200, 19, 31, 20, 60 FROM "
                + "(SELECT md5('space' || g)::uuid AS id, g FROM generate_series(1, 1250) g) s, generate_series(1, 8) v, "
                + "LATERAL generate_series(0, CASE WHEN s.g = 1 THEN 743 ELSE 1 END) h");
        run(c, "INSERT INTO reading_day (space_id, variable_id, day, sum, min, max, mean, n) "
                + "SELECT " + SPACE1 + ", v, current_date - d, 28800, 19, 31, 20, 1440 FROM generate_series(1, 8) v, generate_series(0, 30) d");
        run(c, "INSERT INTO zone (zone_id, space_id, name, version, polygon_px, active) "
                + "SELECT md5('zone' || g)::uuid, md5('space' || g)::uuid, 'Z', 1, '[]'::jsonb, true FROM generate_series(1, 1250) g");
        run(c, "INSERT INTO occupancy_count (space_id, zone_id, ts, count, quality, config_version, zone_version, node_id, msg_id) "
                + "SELECT md5('space' || g)::uuid, md5('zone' || g)::uuid, date_trunc('minute', now()) - m * interval '1 minute', 3, 'ok', 1, 1, "
                + "md5('node' || g)::uuid, gen_random_uuid() FROM generate_series(1, 1250) g, generate_series(0, 7) m");
        run(c, "INSERT INTO node_assignment (node_assignment_id, node_id, space_id, valid) SELECT gen_random_uuid(), md5('node' || g)::uuid, "
                + "md5('space' || g)::uuid, CASE WHEN p < 7 THEN tstzrange(now() - interval '30 days' + p * interval '3 days', "
                + "now() - interval '30 days' + (p + 1) * interval '3 days') ELSE tstzrange(now() - interval '9 days', NULL) END "
                + "FROM generate_series(1, 1250) g, generate_series(0, 7) p");
        run(c, "INSERT INTO command (command_id, node_id, kind, class, params, state, origin_kind, origin_id, created_at, expires_at) "
                + "SELECT gen_random_uuid(), md5('node' || ((n - 1) / 8 + 1))::uuid, 'ping', 'interactive', '{}'::jsonb, "
                + "CASE WHEN n % 20 = 0 THEN 'created' ELSE 'succeeded' END, 'user', gen_random_uuid(), now() - n * interval '1 minute', "
                + "now() - n * interval '1 minute' + interval '60 seconds' FROM generate_series(1, 10000) n");
        run(c, "ANALYZE");
        space = one("SELECT " + SPACE1);
        node = one("SELECT md5('node1')::uuid");
        pendingNode = one("SELECT node_id FROM command WHERE state = 'created' LIMIT 1");
        now = Instant.now().truncatedTo(ChronoUnit.MINUTES);
        assertThat(count(c, "SELECT count(*) FROM reading_minute")).isEqualTo(357_120);
        assertThat(count(c, "SELECT count(*) FROM command WHERE state IN ('succeeded','failed','expired')")).isEqualTo(9_500);
    }

    @AfterAll
    static void report() throws Exception {
        c.close();
        Files.createDirectories(Path.of("target"));
        Files.write(Path.of("target", "explain-ap.txt"), REPORT, StandardCharsets.UTF_8);
        REPORT.forEach(System.out::println);
    }

    @Test
    @DisplayName("SPEC-001 R10 (AP-01): el estado actual de un espacio usa pk_space_state")
    void ap01() throws Exception {
        assertThat(indexes(plan("SELECT variable_id, value, category, ts FROM space_state WHERE space_id = '" + space + "'")))
                .containsExactly("pk_space_state");
    }

    @Test
    @DisplayName("SPEC-001 R10 (AP-03): la serie por minuto de 48 h usa pk_reading_minute y recorre como máximo 2 particiones")
    void ap03() throws Exception {
        String json = plan("SELECT ts, mean, min, max FROM reading_minute WHERE space_id = '" + space + "' AND variable_id = 1 "
                + "AND ts >= '" + now.minus(48, ChronoUnit.HOURS) + "'::timestamptz AND ts < '" + now + "'::timestamptz ORDER BY ts");
        assertThat(indexes(json)).containsExactly("pk_reading_minute");
        assertThat(relations(json, "reading_minute_p")).hasSizeBetween(1, 2);
    }

    @Test
    @DisplayName("SPEC-001 R10 (AP-04): la serie por hora de 31 días usa pk_reading_hour y es más rápida que los crudos (MEDIDO)")
    void ap04() throws Exception {
        String hourly = "SELECT hour, mean, min, max FROM reading_hour WHERE space_id = '" + space + "' AND variable_id = 1 "
                + "AND hour >= date_trunc('hour', now()) - interval '31 days' ORDER BY hour";
        String raw = "SELECT date_trunc('hour', ts) AS h, avg(mean), min(min), max(max) FROM reading_minute WHERE space_id = '" + space
                + "' AND variable_id = 1 AND ts >= date_trunc('hour', now()) - interval '31 days' GROUP BY 1 ORDER BY 1";
        assertThat(indexes(plan(hourly))).containsExactly("pk_reading_hour");
        double agg = medianMs(hourly);
        double crude = medianMs(raw);
        REPORT.add(String.format("MEDIDO AP-04 por hora: %.3f ms; sobre crudos: %.3f ms (mediana de 30, local, 357 120 filas)", agg, crude));
        assertThat(agg).isLessThan(crude);
    }

    @Test
    @DisplayName("SPEC-001 R10 (AP-01): el estado actual es más rápido que reconstruirlo desde los crudos (MEDIDO)")
    void ap01VersusRaw() throws Exception {
        String state = "SELECT variable_id, value, ts FROM space_state WHERE space_id = '" + space + "'";
        String raw = "SELECT DISTINCT ON (variable_id) variable_id, mean, ts FROM reading_minute WHERE space_id = '" + space
                + "' AND ts >= now() - interval '31 days' ORDER BY variable_id, ts DESC";
        double agg = medianMs(state);
        double crude = medianMs(raw);
        REPORT.add(String.format("MEDIDO AP-01 space_state: %.3f ms; sobre crudos: %.3f ms (mediana de 30, local)", agg, crude));
        assertThat(agg).isLessThan(crude);
    }

    @Test
    @DisplayName("SPEC-001 R10 (AP-06): la inserción idempotente arbitra con la clave natural de cada tabla")
    void ap06() throws Exception {
        String reading = plan("INSERT INTO reading_minute (space_id, variable_id, ts, mean, min, max, n, node_id, msg_id, ts_skewed) VALUES ('" + space
                + "', 1, now(), 1, 1, 1, 1, '" + node + "', gen_random_uuid(), false) ON CONFLICT (space_id, variable_id, ts) DO UPDATE "
                + "SET mean = excluded.mean WHERE reading_minute.ts_skewed AND NOT excluded.ts_skewed");
        assertThat(arbiters(reading)).containsExactly("pk_reading_minute");
        String occupancy = plan("INSERT INTO occupancy_count (space_id, zone_id, ts, count, quality, config_version, zone_version, node_id, msg_id) "
                + "VALUES ('" + space + "', md5('zone1')::uuid, now(), 1, 'ok', 1, 1, '" + node + "', gen_random_uuid()) "
                + "ON CONFLICT (space_id, zone_id, ts) DO UPDATE SET count = excluded.count WHERE occupancy_count.ts_skewed AND NOT excluded.ts_skewed");
        assertThat(arbiters(occupancy)).containsExactly("pk_occupancy_count");
    }

    @Test
    @DisplayName("SPEC-001 R10 (AP-07): el recálculo de la hora usa pk_reading_minute y la escritura arbitra con pk_reading_hour y pk_reading_day")
    void ap07() throws Exception {
        String hour = now.truncatedTo(ChronoUnit.HOURS).minus(2, ChronoUnit.HOURS).toString();
        String recompute = plan("SELECT sum(mean), min(min), max(max), count(*) FROM reading_minute WHERE space_id = '" + space
                + "' AND variable_id = 1 AND ts >= '" + hour + "'::timestamptz AND ts < '" + hour + "'::timestamptz + interval '1 hour'");
        assertThat(indexes(recompute)).containsExactly("pk_reading_minute");
        String upsertHour = plan("INSERT INTO reading_hour (space_id, variable_id, hour, sum, n) VALUES ('" + space + "', 1, '" + hour
                + "', 1, 1) ON CONFLICT (space_id, variable_id, hour) DO UPDATE SET sum = excluded.sum, n = excluded.n");
        assertThat(arbiters(upsertHour)).containsExactly("pk_reading_hour");
        String upsertDay = plan("INSERT INTO reading_day (space_id, variable_id, day, sum, n) VALUES ('" + space
                + "', 1, current_date, 1, 1) ON CONFLICT (space_id, variable_id, day) DO UPDATE SET sum = excluded.sum, n = excluded.n");
        assertThat(arbiters(upsertDay)).containsExactly("pk_reading_day");
    }

    @Test
    @DisplayName("SPEC-001 R10 (AP-08): el espacio vigente de un nodo usa ix_node_assignment_open")
    void ap08() throws Exception {
        assertThat(indexes(plan("SELECT space_id FROM node_assignment WHERE node_id = '" + node + "' AND upper_inf(valid)")))
                .containsExactly("ix_node_assignment_open");
    }

    @Test
    @DisplayName("SPEC-001 R10 (AP-16): las órdenes pendientes de un nodo usan ix_command_pending")
    void ap16() throws Exception {
        assertThat(indexes(plan("SELECT command_id FROM command WHERE node_id = '" + pendingNode
                + "' AND state IN ('created', 'sent', 'received', 'executing') ORDER BY created_at")))
                .containsExactly("ix_command_pending");
    }

    @Test
    @DisplayName("SPEC-001 R10: todo índice del esquema figura en data-model y todo índice del documento existe")
    void closedIndexList() throws Exception {
        String doc = Files.readString(DATA_MODEL, StandardCharsets.UTF_8);
        Set<String> inSchema = new TreeSet<>();
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(
                "SELECT i.indexname FROM pg_indexes i JOIN pg_class k ON k.relname = i.indexname AND k.relnamespace = 'public'::regnamespace "
                        + "WHERE i.schemaname = 'public' AND i.tablename <> 'flyway_schema_history' AND NOT k.relispartition AND NOT EXISTS (SELECT 1 FROM pg_constraint c WHERE c.conindid = k.oid)")) {
            while (rs.next()) {
                inSchema.add(rs.getString(1));
            }
        }
        assertThat(inSchema).isNotEmpty();
        List<String> missingInDoc = inSchema.stream().filter(n -> !doc.contains(n)).toList();
        assertThat(missingInDoc).as("índices del esquema que data-model no nombra").isEmpty();

        Set<String> names = new HashSet<>();
        try (Statement s = c.createStatement()) {
            for (String q : Arrays.asList("SELECT relname FROM pg_class WHERE relkind IN ('i','I')", "SELECT conname FROM pg_constraint")) {
                try (ResultSet rs = s.executeQuery(q)) {
                    while (rs.next()) {
                        names.add(rs.getString(1));
                    }
                }
            }
        }
        Matcher m = Pattern.compile("`((?:ix|uq|ex|brin)_[a-z0-9_]+)").matcher(doc);
        List<String> missingInDb = new ArrayList<>();
        while (m.find()) {
            if (!names.contains(m.group(1))) {
                missingInDb.add(m.group(1));
            }
        }
        assertThat(missingInDb).as("índices de data-model que no existen").isEmpty();
    }

    // ---- utilidades ----

    private static String one(String sql) throws Exception {
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
            rs.next();
            return rs.getString(1);
        }
    }

    private static String plan(String sql) throws Exception {
        return one("EXPLAIN (FORMAT JSON) " + sql);
    }

    /** Nombres de índice de los nodos de acceso, reemplazando el de una partición por el de su índice padre. */
    private static List<String> indexes(String json) throws Exception {
        List<String> out = new ArrayList<>();
        Matcher m = Pattern.compile("\"Index Name\":\\s*\"([^\"]+)\"").matcher(json);
        while (m.find()) {
            String parent = one("SELECT coalesce((SELECT p.relname FROM pg_inherits i JOIN pg_class p ON p.oid = i.inhparent "
                    + "WHERE i.inhrelid = c.oid), c.relname) FROM pg_class c WHERE c.relname = '" + m.group(1) + "'");
            if (!out.contains(parent)) {
                out.add(parent);
            }
        }
        return out;
    }

    private static List<String> arbiters(String json) throws Exception {
        Matcher m = Pattern.compile("\"Conflict Arbiter Indexes\":\\s*\\[([^\\]]*)\\]").matcher(json);
        assertThat(m.find()).as("plan con arbitraje de conflicto").isTrue();
        List<String> out = new ArrayList<>();
        for (String raw : m.group(1).split(",")) {
            String name = raw.replace("\"", "").trim();
            out.add(one("SELECT coalesce((SELECT p.relname FROM pg_inherits i JOIN pg_class p ON p.oid = i.inhparent "
                    + "WHERE i.inhrelid = c.oid), c.relname) FROM pg_class c WHERE c.relname = '" + name + "'"));
        }
        return out;
    }

    private static Set<String> relations(String json, String prefix) {
        Set<String> out = new TreeSet<>();
        Matcher m = Pattern.compile("\"Relation Name\":\\s*\"(" + prefix + "[^\"]*)\"").matcher(json);
        while (m.find()) {
            out.add(m.group(1));
        }
        return out;
    }

    private static double medianMs(String sql) throws Exception {
        double[] t = new double[30];
        for (int i = 0; i < 40; i++) {
            long t0 = System.nanoTime();
            try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(sql)) {
                while (rs.next()) {
                    rs.getObject(1);
                }
            }
            if (i >= 10) {
                t[i - 10] = (System.nanoTime() - t0) / 1e6;
            }
        }
        Arrays.sort(t);
        return t[t.length / 2];
    }
}
