package pe.edu.pucp.tesis.spazia.assistant.internal.budget;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Timestamp;
import java.sql.Types;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import pe.edu.pucp.tesis.spazia.assistant.AiSpendQuery;
import pe.edu.pucp.tesis.spazia.assistant.AiSpendThresholdReached;
import pe.edu.pucp.tesis.spazia.assistant.internal.settings.AiSettingsStore;

/**
 * Cuotas, presupuestos y tope por espacio (FE-85, INV-15, SPEC-019 R6 a R8, §2.3): cada reserva es una transacción de UPSERT
 * condicionales; si alguno no cabe, no se reserva nada. Los contadores son independientes de las conversaciones.
 */
@Service
class JdbcAiBudget implements AiBudget, AiSpendQuery {

    static final ZoneId LIMA = ZoneId.of("America/Lima");
    private static final BigDecimal UNLIMITED = new BigDecimal("1000000");

    private final JdbcClient jdbc;
    private final AiSettingsStore settings;
    private final TransactionTemplate tx;
    private final ApplicationEventPublisher events;
    private final Clock clock;

    JdbcAiBudget(JdbcClient jdbc, AiSettingsStore settings, TransactionTemplate tx, ApplicationEventPublisher events, Clock clock) {
        this.jdbc = jdbc;
        this.settings = settings;
        this.tx = tx;
        this.events = events;
        this.clock = clock;
    }

    @Override
    public Reservation reserve(ReserveRequest request) {
        AiSettingsStore.AiSettings s = settings.get();
        Instant now = clock.instant();
        ZonedDateTime local = now.atZone(LIMA);
        LocalDate day = local.toLocalDate();
        LocalDate month = day.withDayOfMonth(1);
        Instant nextDay = day.plusDays(1).atStartOfDay(LIMA).toInstant();
        Instant nextMonth = month.plusMonths(1).atStartOfDay(LIMA).toInstant();
        String role = request.role().name().toLowerCase(java.util.Locale.ROOT);
        boolean staff = request.role() != Role.USER;
        boolean chat = request.feature() == Feature.ASSISTANT;
        BigDecimal r = s.maxCostPerQuestion();
        return tx.execute(status -> {
            int remaining = 0;
            if (request.userId() != null && chat) {
                BigDecimal daily = !staff ? UNLIMITED : role.equals("admin") ? s.adminDailyBudget() : s.operatorDailyBudget();
                int limit = s.dailyQuestions(role);
                int used = userQuota(request.userId(), "day", day, 1, r, limit, daily, nextDay,
                        staff ? "budget_exhausted" : "quota_exhausted", now);
                if (staff) {
                    BigDecimal monthly = role.equals("admin") ? s.adminMonthlyBudget() : s.operatorMonthlyBudget();
                    userQuota(request.userId(), "month", month, 1, r, Integer.MAX_VALUE, monthly, nextMonth, "budget_exhausted", now);
                }
                remaining = Math.max(0, limit - used);
            }
            // El tope por espacio y el de la plataforma protegen el gasto de cualquier función.
            spaceBudget(request.spaceId(), month, r, s, nextMonth, now);
            platformBudget(month, r, s, nextMonth, now);
            UUID id = UUID.randomUUID();
            jdbc.sql("""
                            INSERT INTO ai_question (ai_question_id, feature, app_user_id, role, space_id, ai_conversation_id, status,
                                                     reserved_usd, cost_usd, steps, tool_calls, tools, omitted_figures,
                                                     prompt_version, created_at)
                            VALUES (?, ?, ?, ?, ?, ?, 'reserved', ?, 0, 0, 0, '{}', 0, 'v1', ?)""")
                    .param(id).param(request.feature().name().toLowerCase(java.util.Locale.ROOT)).param(new org.springframework.jdbc.core.SqlParameterValue(Types.OTHER, request.userId()))
                    .param(role).param(request.spaceId()).param(new org.springframework.jdbc.core.SqlParameterValue(Types.OTHER, request.conversationId())).param(r)
                    .param(Timestamp.from(now)).update();
            return new Reservation(id, r, remaining);
        });
    }

    private int userQuota(UUID user, String period, LocalDate start, int questions, BigDecimal r, int limit, BigDecimal budget,
            Instant retry, String code, Instant now) {
        jdbc.sql("""
                        INSERT INTO ai_user_quota (app_user_id, period, period_start, questions, committed_usd, reserved_usd, updated_at)
                        VALUES (?, ?, ?, 0, 0, 0, ?) ON CONFLICT DO NOTHING""")
                .params(user, period, Date.valueOf(start), Timestamp.from(now)).update();
        return jdbc.sql("""
                        UPDATE ai_user_quota SET questions = questions + ?, reserved_usd = reserved_usd + ?, updated_at = ?
                        WHERE app_user_id = ? AND period = ? AND period_start = ? AND questions + ? <= ?
                          AND committed_usd + reserved_usd + ? <= ?
                        RETURNING questions""")
                .params(questions, r, Timestamp.from(now), user, period, Date.valueOf(start), questions, limit, r, budget)
                .query(Integer.class).optional().orElseThrow(() -> new BudgetDenied(code, retry));
    }

    private void spaceBudget(UUID space, LocalDate month, BigDecimal r, AiSettingsStore.AiSettings s, Instant retry, Instant now) {
        jdbc.sql("""
                        INSERT INTO ai_space_budget (space_id, month, cap_usd, committed_usd, reserved_usd, updated_at)
                        SELECT ?, ?, coalesce((SELECT cap_usd FROM ai_space_cap WHERE space_id = ?), ?), 0, 0, ?
                        ON CONFLICT DO NOTHING""")
                .params(space, Date.valueOf(month), space, s.spaceMonthlyCap(), Timestamp.from(now)).update();
        int updated = jdbc.sql("""
                        UPDATE ai_space_budget SET reserved_usd = reserved_usd + ?, updated_at = ?
                        WHERE space_id = ? AND month = ? AND committed_usd + reserved_usd + ? <= cap_usd""")
                .params(r, Timestamp.from(now), space, Date.valueOf(month), r).update();
        if (updated == 0) {
            throw new BudgetDenied("space_cap_reached", retry);
        }
    }

    private void platformBudget(LocalDate month, BigDecimal r, AiSettingsStore.AiSettings s, Instant retry, Instant now) {
        jdbc.sql("""
                        INSERT INTO ai_platform_budget (month, cap_usd, committed_usd, reserved_usd, updated_at)
                        VALUES (?, ?, 0, 0, ?) ON CONFLICT DO NOTHING""")
                .params(Date.valueOf(month), s.platformMonthlyBudget(), Timestamp.from(now)).update();
        int updated = jdbc.sql("""
                        UPDATE ai_platform_budget SET reserved_usd = reserved_usd + ?, cap_usd = ?, updated_at = ?
                        WHERE month = ? AND committed_usd + reserved_usd + ? <= ?""")
                .params(r, s.platformMonthlyBudget(), Timestamp.from(now), Date.valueOf(month), r, s.platformMonthlyBudget()).update();
        if (updated == 0) {
            throw new BudgetDenied("platform_budget_exhausted", retry);
        }
    }

    @Override
    public void confirm(UUID questionId, BigDecimal actualCostUsd) {
        settle(questionId, actualCostUsd, false, "answered");
    }

    @Override
    public void release(UUID questionId, BigDecimal billedCostUsd, boolean refundQuestion) {
        settle(questionId, billedCostUsd, refundQuestion, "failed");
    }

    private record Pending(UUID userId, UUID spaceId, String role, String feature, BigDecimal reserved, Instant createdAt) {
    }

    /** Libera la reserva y confirma el costo real una sola vez (solo desde el estado reservado). */
    private void settle(UUID questionId, BigDecimal cost, boolean refund, String status) {
        Instant now = clock.instant();
        tx.executeWithoutResult(t -> {
            Pending p = jdbc.sql("""
                            UPDATE ai_question SET status = ?, cost_usd = ?, finished_at = ?
                            WHERE ai_question_id = ? AND status = 'reserved'
                            RETURNING app_user_id, space_id, role, feature, reserved_usd, created_at""")
                    .params(status, cost, Timestamp.from(now), questionId)
                    .query((rs, i) -> new Pending(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getString(3),
                            rs.getString(4), rs.getBigDecimal(5), rs.getTimestamp(6).toInstant()))
                    .optional().orElse(null);
            if (p == null) {
                return;
            }
            LocalDate day = p.createdAt().atZone(LIMA).toLocalDate();
            LocalDate month = day.withDayOfMonth(1);
            if (p.userId() != null && p.feature().equals("assistant")) {
                jdbc.sql("""
                                UPDATE ai_user_quota SET reserved_usd = greatest(reserved_usd - ?, 0), committed_usd = committed_usd + ?,
                                       questions = greatest(questions - ?, 0), updated_at = ?
                                WHERE app_user_id = ? AND ((period = 'day' AND period_start = ?) OR (period = 'month' AND period_start = ?))""")
                        .params(p.reserved(), cost, refund ? 1 : 0, Timestamp.from(now), p.userId(), Date.valueOf(day), Date.valueOf(month))
                        .update();
            }
            jdbc.sql("""
                            UPDATE ai_space_budget SET reserved_usd = greatest(reserved_usd - ?, 0), committed_usd = committed_usd + ?,
                                   updated_at = ? WHERE space_id = ? AND month = ?""")
                    .params(p.reserved(), cost, Timestamp.from(now), p.spaceId(), Date.valueOf(month)).update();
            jdbc.sql("""
                            UPDATE ai_platform_budget SET reserved_usd = greatest(reserved_usd - ?, 0),
                                   committed_usd = committed_usd + ?, updated_at = ? WHERE month = ?""")
                    .params(p.reserved(), cost, Timestamp.from(now), Date.valueOf(month)).update();
            alert(p.spaceId(), month, now);
        });
    }

    /** Aviso al cruzar el umbral, una sola vez por espacio y mes (R8). */
    private void alert(UUID space, LocalDate month, Instant now) {
        int pct = settings.get().alertThresholdPct();
        jdbc.sql("""
                        UPDATE ai_space_budget SET alerted_at = ?
                        WHERE space_id = ? AND month = ? AND alerted_at IS NULL AND cap_usd > 0 AND committed_usd >= cap_usd * ? / 100
                        RETURNING cap_usd, committed_usd""")
                .params(Timestamp.from(now), space, Date.valueOf(month), pct)
                .query((rs, i) -> new AiSpendThresholdReached(space, YearMonth.from(month), pct, rs.getBigDecimal(1),
                        rs.getBigDecimal(2), now))
                .optional().ifPresent(events::publishEvent);
    }

    /** Reservas huérfanas de una réplica caída: se liberan a los 5 minutos. */
    @Scheduled(fixedDelayString = "PT1M", initialDelayString = "PT1M")
    void sweep() {
        jdbc.sql("SELECT ai_question_id FROM ai_question WHERE status = 'reserved' AND created_at < ? LIMIT 200")
                .param(Timestamp.from(clock.instant().minusSeconds(300))).query(UUID.class).list()
                .forEach(id -> release(id, BigDecimal.ZERO, false));
    }

    @Override
    public AiMonthSpend monthSpend(YearMonth month) {
        Date start = Date.valueOf(month.atDay(1));
        Map<UUID, BigDecimal> bySpace = new LinkedHashMap<>();
        BigDecimal[] totals = {BigDecimal.ZERO, BigDecimal.ZERO};
        jdbc.sql("SELECT space_id, committed_usd, reserved_usd FROM ai_space_budget WHERE month = ?").param(start)
                .query(rs -> {
                    bySpace.put(rs.getObject(1, UUID.class), rs.getBigDecimal(2));
                    totals[0] = totals[0].add(rs.getBigDecimal(2));
                    totals[1] = totals[1].add(rs.getBigDecimal(3));
                });
        return new AiMonthSpend(month, totals[0], totals[1], bySpace);
    }
}
