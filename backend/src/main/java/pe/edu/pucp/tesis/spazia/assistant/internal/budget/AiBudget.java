package pe.edu.pucp.tesis.spazia.assistant.internal.budget;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/** Reserva atómica de cuota y costo de IA, compartida por el chat y la narración (SPEC-019 §2.2, SPEC-020); nunca llama al modelo. */
public interface AiBudget {

    Reservation reserve(ReserveRequest request) throws BudgetDenied;

    void confirm(UUID questionId, BigDecimal actualCostUsd);

    /** Libera la reserva; {@code refundQuestion} devuelve la pregunta al contador si no hubo tokens facturados. */
    void release(UUID questionId, BigDecimal billedCostUsd, boolean refundQuestion);

    /** {@code userId} y {@code role} son nulos en tareas; {@code conversationId} es nulo fuera del chat. */
    record ReserveRequest(Feature feature, UUID userId, Role role, UUID spaceId, UUID conversationId) {
    }

    record Reservation(UUID questionId, BigDecimal reservedUsd, int questionsRemaining) {
    }

    enum Feature { ASSISTANT, REPORT_SUMMARY, DAILY_OPS }

    enum Role { USER, OPERATOR, ADMIN }

    /** Código: quota_exhausted, budget_exhausted, space_cap_reached o platform_budget_exhausted. */
    final class BudgetDenied extends RuntimeException {

        private final String code;
        private final Instant retryAfter;

        public BudgetDenied(String code, Instant retryAfter) {
            super(code);
            this.code = code;
            this.retryAfter = retryAfter;
        }

        public String code() {
            return code;
        }

        public Instant retryAfter() {
            return retryAfter;
        }
    }
}
