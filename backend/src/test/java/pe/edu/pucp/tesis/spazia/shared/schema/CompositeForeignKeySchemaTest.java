package pe.edu.pucp.tesis.spazia.shared.schema;

import static org.assertj.core.api.Assertions.assertThat;
import static pe.edu.pucp.tesis.spazia.shared.schema.Fx.exec;
import static pe.edu.pucp.tesis.spazia.shared.schema.Fx.sqlState;

import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.edu.pucp.tesis.support.TestDatabase;

/** SPEC-001 R3 (D-11): las FK compuestas del catálogo son las de data-model y una referencia cruzada entre espacios se rechaza. */
class CompositeForeignKeySchemaTest {

    private static final String FK_VIOLATION = "23503";
    private static Connection c;

    @BeforeAll
    static void open() throws Exception {
        c = TestDatabase.isolated().owner();
    }

    @AfterAll
    static void close() throws Exception {
        c.close();
    }

    @Test
    @DisplayName("SPEC-001 R3: las FK compuestas de pg_constraint coinciden con las de data-model")
    void r3CatalogMatchesDocument() throws Exception {
        List<String> actual = new ArrayList<>();
        try (Statement s = c.createStatement(); ResultSet rs = s.executeQuery(
                "SELECT k.conrelid::regclass || ' -> ' || k.confrelid::regclass || ' (' || "
                        + "(SELECT string_agg(a.attname, ',' ORDER BY u.ord) FROM unnest(k.conkey) WITH ORDINALITY u(attnum, ord) "
                        + "JOIN pg_attribute a ON a.attrelid = k.conrelid AND a.attnum = u.attnum) || ')' "
                        + "FROM pg_constraint k JOIN pg_class cl ON cl.oid = k.conrelid WHERE k.contype = 'f' "
                        + "AND array_length(k.conkey, 1) > 1 AND NOT cl.relispartition ORDER BY 1")) {
            while (rs.next()) {
                actual.add(rs.getString(1));
            }
        }
        assertThat(actual).containsExactlyInAnyOrder(
                "reading_minute -> space_variable (space_id,variable_id)",
                "reading_hour -> space_variable (space_id,variable_id)",
                "reading_day -> space_variable (space_id,variable_id)",
                "space_state -> space_variable (space_id,variable_id)",
                "alert_rule -> space_variable (space_id,variable_id)",
                "occupancy_count -> zone (space_id,zone_id)",
                "occupancy_hour -> zone (space_id,zone_id)",
                "occupancy_day -> zone (space_id,zone_id)",
                "reservation -> calendar_slot (space_id,calendar_slot_id)",
                "closure -> calendar_slot (space_id,calendar_slot_id)",
                "event -> calendar_slot (space_id,calendar_slot_id)",
                "alert -> alert_rule (space_id,alert_rule_id)",
                "notification -> alert (space_id,alert_id)",
                "work_item -> alert (space_id,alert_id)",
                "notification -> recipient_rule (space_id,recipient_rule_id)",
                "notice -> closure (space_id,closure_id)",
                "webhook_delivery -> webhook (space_id,webhook_id)",
                // F4 (SPEC-022 y SPEC-024 §2.1 E; D-11): FK compuestas de las tablas nuevas.
                "count_quality_day -> zone (space_id,zone_id)",
                "webhook_delivery_attempt -> webhook_delivery (space_id,webhook_delivery_id)",
                "api_client_usage_hour -> api_client_space (api_client_id,space_id)",
                "validation_session -> validation_campaign (space_id,campaign_id)",
                "validation_session_part -> validation_session (space_id,session_id)",
                // F5 (SPEC-025, SPEC-026, SPEC-029 y SPEC-030; D-11): FK compuestas de las tablas y columnas nuevas.
                "event_registration -> event (space_id,event_id)",
                "waitlist_entry -> event (space_id,event_id)",
                "reservation -> reservation_series (space_id,series_id)",
                "reservation_series_occurrence -> reservation_series (space_id,series_id)",
                "newsletter_issue -> newsletter (space_id,newsletter_id)",
                "survey_question -> survey (space_id,survey_id)",
                "survey_response -> survey (space_id,survey_id)",
                "survey_participation -> survey (space_id,survey_id)",
                "work_item -> incident (space_id,incident_id)",
                "work_item -> asset (space_id,asset_id)");
    }

    @Test
    @DisplayName("SPEC-001 R3: insertar en A una fila que apunta a un objeto de B se rechaza por FK (23503)")
    void r3CrossSpaceRejected() throws Exception {
        UUID a = Fx.space(c);
        UUID b = Fx.space(c);
        Fx.variable(c, b, 1);
        UUID zoneB = Fx.zone(c, b);
        UUID slotB = Fx.slot(c, b, "2030-01-01T10:00Z", "2030-01-01T11:00Z", "closure");
        UUID node = Fx.node(c);
        UUID user = Fx.user(c, "user");

        // space_variable
        assertThat(sqlState(() -> exec(c, "INSERT INTO reading_minute (space_id, variable_id, ts, mean, min, max, n, node_id, msg_id) "
                + "VALUES (?, 1, now(), 1, 1, 1, 1, ?, gen_random_uuid())", a, node))).isEqualTo(FK_VIOLATION);
        // zone
        assertThat(sqlState(() -> exec(c, "INSERT INTO occupancy_day (space_id, zone_id, day, n_valid, n_expected) VALUES (?, ?, current_date, 0, 0)",
                a, zoneB))).isEqualTo(FK_VIOLATION);
        // calendar_slot
        assertThat(sqlState(() -> exec(c, "INSERT INTO closure (closure_id, space_id, calendar_slot_id, reason, description, notify_affected) "
                + "VALUES (gen_random_uuid(), ?, ?, 'maintenance', 'd', false)", a, slotB))).isEqualTo(FK_VIOLATION);
        assertThat(sqlState(() -> exec(c, "INSERT INTO reservation (reservation_id, space_id, calendar_slot_id, app_user_id, status, "
                + "starts_at, ends_at, party_size) VALUES (gen_random_uuid(), ?, ?, ?, 'confirmed', now(), now() + interval '1 hour', 1)",
                a, slotB, user))).isEqualTo(FK_VIOLATION);

        // alert_rule, alert, recipient_rule, closure y webhook de B
        UUID rule = UUID.randomUUID();
        exec(c, "INSERT INTO alert_rule (alert_rule_id, space_id, source, variable_id, operator, threshold_high, hold_seconds, hysteresis, "
                + "severity, enabled) VALUES (?, ?, 'variable', 1, 'above', 30, 0, 1, 'low', true)", rule, b);
        assertThat(sqlState(() -> exec(c, "INSERT INTO alert (alert_id, space_id, alert_rule_id, state, severity, opened_at) "
                + "VALUES (gen_random_uuid(), ?, ?, 'open', 'low', now())", a, rule))).isEqualTo(FK_VIOLATION);
        UUID alertB = UUID.randomUUID();
        exec(c, "INSERT INTO alert (alert_id, space_id, alert_rule_id, state, severity, opened_at) VALUES (?, ?, ?, 'open', 'low', now())",
                alertB, b, rule);
        assertThat(sqlState(() -> exec(c, "INSERT INTO work_item (work_item_id, space_id, title, description, status, priority, alert_id, created_by) "
                + "VALUES (gen_random_uuid(), ?, 't', 'd', 'todo', 'low', ?, ?)", a, alertB, user))).isEqualTo(FK_VIOLATION);
        UUID ruleB = UUID.randomUUID();
        exec(c, "INSERT INTO recipient_rule (recipient_rule_id, space_id, stage, min_severity, target_role, channel, enabled) "
                + "VALUES (?, ?, 'initial', 'low', 'operator', 'platform', true)", ruleB, b);
        String notification = "INSERT INTO notification (notification_id, space_id, source_kind, source_id, alert_id, recipient_id, "
                + "recipient_rule_id, stage, channel, state, next_attempt_at, template_code, payload) "
                + "VALUES (gen_random_uuid(), ?, ?, gen_random_uuid(), ?, ?, ?, 'initial', 'platform', 'pending', now(), 't', '{}'::jsonb)";
        assertThat(sqlState(() -> exec(c, notification, a, "alert", alertB, user, null))).isEqualTo(FK_VIOLATION);
        assertThat(sqlState(() -> exec(c, notification, a, "system", null, user, ruleB))).isEqualTo(FK_VIOLATION);
        UUID closureB = UUID.randomUUID();
        exec(c, "INSERT INTO closure (closure_id, space_id, calendar_slot_id, reason, description, notify_affected) "
                + "VALUES (?, ?, ?, 'maintenance', 'd', false)", closureB, b, slotB);
        assertThat(sqlState(() -> exec(c, "INSERT INTO notice (notice_id, space_id, kind, title, body, closure_id, status) "
                + "VALUES (gen_random_uuid(), ?, 'closure', 't', 'b', ?, 'draft')", a, closureB))).isEqualTo(FK_VIOLATION);
        UUID hook = UUID.randomUUID();
        exec(c, "INSERT INTO webhook (webhook_id, space_id, url, secret_ciphertext, event_types, status) "
                + "VALUES (?, ?, 'https://example.org/h', '\\x00'::bytea, ARRAY['alert.opened'], 'active')", hook, b);
        assertThat(sqlState(() -> exec(c, "INSERT INTO webhook_delivery (webhook_delivery_id, space_id, webhook_id, event_id, event_type, "
                + "payload, state, next_attempt_at) VALUES (gen_random_uuid(), ?, ?, gen_random_uuid(), 'alert', '{}'::jsonb, 'pending', now())",
                a, hook))).isEqualTo(FK_VIOLATION);
    }
}
