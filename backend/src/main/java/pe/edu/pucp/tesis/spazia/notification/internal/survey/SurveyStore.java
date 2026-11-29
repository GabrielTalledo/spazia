package pe.edu.pucp.tesis.spazia.notification.internal.survey;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Encuestas y sus preguntas (FE-38). No toca respuestas ni participaciones, que tienen su propio acceso (SPEC-026 R12). */
@Component
class SurveyStore {

    /** Encuesta con su estado efectivo: una abierta cuyo plazo venció figura cerrada. */
    record Survey(UUID id, UUID space, String title, String status, Instant opensAt, Instant closesAt, Instant createdAt, int version) {
    }

    private static final String SELECT = "SELECT survey_id, space_id, title, "
            + "CASE WHEN status = 'open' AND closes_at <= :now THEN 'closed' ELSE status END AS effective, "
            + "opens_at, closes_at, created_at, version FROM survey WHERE space_id = :space";

    private final JdbcClient jdbc;
    private final JsonMapper json;

    SurveyStore(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    Optional<Survey> find(UUID space, UUID id, Instant now) {
        return jdbc.sql(SELECT + " AND survey_id = :id").param("now", utc(now)).param("space", space).param("id", id)
                .query((rs, n) -> row(rs)).optional();
    }

    /** Igual que {@link #find}, reteniendo la fila para que no se cierre mientras se registra una respuesta. */
    Optional<Survey> lockShared(UUID space, UUID id, Instant now) {
        return jdbc.sql(SELECT + " AND survey_id = :id FOR SHARE").param("now", utc(now)).param("space", space).param("id", id)
                .query((rs, n) -> row(rs)).optional();
    }

    /** Más recientes primero; usa {@code ix_survey_space}. */
    List<Survey> page(UUID space, String status, Instant beforeTs, UUID beforeId, int size, Instant now) {
        String sql = "SELECT * FROM (" + SELECT + ") s WHERE (CAST(:status AS text) IS NULL OR effective = CAST(:status AS text))"
                + " AND (CAST(:ts AS timestamptz) IS NULL OR (created_at, survey_id) < (CAST(:ts AS timestamptz), CAST(:id AS uuid)))"
                + " ORDER BY created_at DESC, survey_id DESC LIMIT :size";
        return jdbc.sql(sql).param("now", utc(now)).param("space", space).param("status", status).param("ts", utc(beforeTs))
                .param("id", beforeId).param("size", size).query((rs, n) -> row(rs)).list();
    }

    List<SurveyInput.Question> questions(UUID survey) {
        return jdbc.sql("SELECT question_id, kind, prompt, to_json(options)::text FROM survey_question WHERE survey_id = ? "
                        + "ORDER BY position")
                .param(survey).query((rs, n) -> new SurveyInput.Question(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3),
                        options(rs.getString(4)))).list();
    }

    void insert(UUID id, UUID space, String title, Instant closesAt, UUID author, Instant now) {
        jdbc.sql("INSERT INTO survey (survey_id, space_id, title, status, closes_at, created_by, created_at, version) "
                        + "VALUES (?, ?, ?, 'draft', ?, ?, ?, 1)")
                .params(id, space, title, utc(closesAt), author, utc(now)).update();
    }

    void replaceQuestions(UUID space, UUID survey, List<SurveyInput.Question> questions) {
        jdbc.sql("DELETE FROM survey_question WHERE survey_id = ?").param(survey).update();
        int position = 1;
        for (SurveyInput.Question q : questions) {
            jdbc.sql("""
                    INSERT INTO survey_question (question_id, survey_id, space_id, position, kind, prompt, options)
                    VALUES (:q, :s, :space, :position, :kind, :prompt, CASE WHEN CAST(:options AS text) IS NULL THEN NULL
                            ELSE ARRAY(SELECT jsonb_array_elements_text(CAST(:options AS jsonb))) END)
                    """).param("q", q.id()).param("s", survey).param("space", space).param("position", position++)
                    .param("kind", q.kind()).param("prompt", q.prompt())
                    .param("options", q.options() == null ? null : json.writeValueAsString(q.options())).update();
        }
    }

    /** Falso si ya no está en borrador o la versión cambió. */
    boolean update(UUID space, UUID id, int expected, String title, Instant closesAt) {
        return jdbc.sql("UPDATE survey SET title = ?, closes_at = ?, version = version + 1 "
                        + "WHERE space_id = ? AND survey_id = ? AND status = 'draft' AND version = ?")
                .params(title, utc(closesAt), space, id, expected).update() == 1;
    }

    /** De borrador a abierta; falso si no estaba en borrador o su plazo ya venció. */
    boolean publish(UUID space, UUID id, Instant now) {
        return jdbc.sql("UPDATE survey SET status = 'open', opens_at = :now, version = version + 1 WHERE space_id = :space "
                        + "AND survey_id = :id AND status = 'draft' AND (closes_at IS NULL OR closes_at > :now)")
                .param("now", utc(now)).param("space", space).param("id", id).update() == 1;
    }

    /** Cierra una abierta y vigente; el cierre queda siempre después de la apertura. */
    boolean close(UUID space, UUID id, Instant now) {
        return jdbc.sql("UPDATE survey SET status = 'closed', closes_at = GREATEST(CAST(:now AS timestamptz), "
                        + "opens_at + interval '1 millisecond'), version = version + 1 WHERE space_id = :space AND survey_id = :id "
                        + "AND status = 'open' AND (closes_at IS NULL OR closes_at > :now)")
                .param("now", utc(now)).param("space", space).param("id", id).update() == 1;
    }

    private List<String> options(String array) {
        if (array == null) {
            return null;
        }
        List<String> out = new ArrayList<>();
        for (JsonNode o : json.readTree(array)) {
            out.add(o.asString());
        }
        return out;
    }

    private static Survey row(ResultSet rs) throws SQLException {
        return new Survey(rs.getObject("survey_id", UUID.class), rs.getObject("space_id", UUID.class), rs.getString("title"),
                rs.getString("effective"), instant(rs, "opens_at"), instant(rs, "closes_at"), instant(rs, "created_at"),
                rs.getInt("version"));
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        OffsetDateTime t = rs.getObject(column, OffsetDateTime.class);
        return t == null ? null : t.toInstant();
    }

    private static OffsetDateTime utc(Instant i) {
        return i == null ? null : i.atOffset(ZoneOffset.UTC);
    }
}
