package pe.edu.pucp.tesis.spazia.assistant.internal.settings;

import java.math.BigDecimal;
import java.sql.Timestamp;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Configuración de cuotas, presupuestos y límites del asistente (FE-85, SPEC-019 R6, R7, R11); fila única. */
@Component
public class AiSettingsStore {

    public record AiSettings(int userDailyQuestions, int operatorDailyQuestions, int adminDailyQuestions,
            BigDecimal operatorDailyBudget, BigDecimal operatorMonthlyBudget, BigDecimal adminDailyBudget,
            BigDecimal adminMonthlyBudget, BigDecimal platformMonthlyBudget, BigDecimal spaceMonthlyCap, int alertThresholdPct,
            BigDecimal maxCostPerQuestion, int maxInputTokens, int maxOutputTokens, int maxConversationTokens) {

        public int dailyQuestions(String role) {
            return role.equals("admin") ? adminDailyQuestions : role.equals("operator") ? operatorDailyQuestions : userDailyQuestions;
        }
    }

    private final JdbcClient jdbc;

    AiSettingsStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public AiSettings get() {
        return jdbc.sql("""
                        SELECT user_daily_questions, operator_daily_questions, admin_daily_questions, operator_daily_budget_usd,
                               operator_monthly_budget_usd, admin_daily_budget_usd, admin_monthly_budget_usd,
                               platform_monthly_budget_usd, space_monthly_cap_usd, alert_threshold_pct, max_cost_per_question_usd,
                               max_input_tokens_per_call, max_output_tokens_per_call, max_tokens_per_conversation
                        FROM ai_settings WHERE ai_settings_id = 1""")
                .query((rs, i) -> new AiSettings(rs.getInt(1), rs.getInt(2), rs.getInt(3), rs.getBigDecimal(4), rs.getBigDecimal(5),
                        rs.getBigDecimal(6), rs.getBigDecimal(7), rs.getBigDecimal(8), rs.getBigDecimal(9), rs.getInt(10),
                        rs.getBigDecimal(11), rs.getInt(12), rs.getInt(13), rs.getInt(14)))
                .single();
    }

    public void save(AiSettings s, UUID by, Instant now) {
        jdbc.sql("""
                        UPDATE ai_settings SET user_daily_questions = ?, operator_daily_questions = ?, admin_daily_questions = ?,
                               operator_daily_budget_usd = ?, operator_monthly_budget_usd = ?, admin_daily_budget_usd = ?,
                               admin_monthly_budget_usd = ?, platform_monthly_budget_usd = ?, space_monthly_cap_usd = ?,
                               alert_threshold_pct = ?, max_cost_per_question_usd = ?, max_input_tokens_per_call = ?,
                               max_output_tokens_per_call = ?, max_tokens_per_conversation = ?, updated_at = ?, updated_by = ?
                        WHERE ai_settings_id = 1""")
                .params(s.userDailyQuestions(), s.operatorDailyQuestions(), s.adminDailyQuestions(), s.operatorDailyBudget(),
                        s.operatorMonthlyBudget(), s.adminDailyBudget(), s.adminMonthlyBudget(), s.platformMonthlyBudget(),
                        s.spaceMonthlyCap(), s.alertThresholdPct(), s.maxCostPerQuestion(), s.maxInputTokens(), s.maxOutputTokens(),
                        s.maxConversationTokens(), Timestamp.from(now), by)
                .update();
    }
}
