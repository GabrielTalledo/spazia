package pe.edu.pucp.tesis.spazia.notification.internal.survey;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/**
 * Respuestas anónimas (FE-38, SPEC-026 R10 a R12): identificador aleatorio, sin persona, sesión, IP ni hora. Este acceso no conoce
 * quién participó y solo devuelve agregados.
 */
@Component
class SurveyAnswers {

    private final JdbcClient jdbc;
    private final JsonMapper json;

    SurveyAnswers(JdbcClient jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
    }

    void add(UUID space, UUID survey, Map<String, Integer> answers) {
        jdbc.sql("INSERT INTO survey_response (response_id, survey_id, space_id, answers) VALUES (?, ?, ?, CAST(? AS jsonb))")
                .params(UUID.randomUUID(), survey, space, json.writeValueAsString(answers)).update();
    }

    long count(UUID survey) {
        return jdbc.sql("SELECT count(*) FROM survey_response WHERE survey_id = ?").param(survey).query(Long.class).single();
    }

    /** Veces que se eligió cada valor, por pregunta. */
    Map<UUID, Map<Integer, Integer>> tallies(UUID survey) {
        Map<UUID, Map<Integer, Integer>> out = new HashMap<>();
        jdbc.sql("SELECT a.key, CAST(a.value AS integer), CAST(count(*) AS integer) FROM survey_response r "
                        + "CROSS JOIN LATERAL jsonb_each_text(r.answers) a WHERE r.survey_id = ? GROUP BY 1, 2")
                .param(survey)
                .query(rs -> {
                    out.computeIfAbsent(UUID.fromString(rs.getString(1)), q -> new HashMap<>()).put(rs.getInt(2), rs.getInt(3));
                });
        return out;
    }
}
