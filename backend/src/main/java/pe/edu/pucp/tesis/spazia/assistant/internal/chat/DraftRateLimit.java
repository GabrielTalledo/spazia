package pe.edu.pucp.tesis.spazia.assistant.internal.chat;

import java.time.Duration;
import java.util.OptionalLong;
import java.util.UUID;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.shared.FixedWindowLimit;

/** Límite de 30 escrituras por minuto y persona de {@code createAssistantDraft} (DLT-028), con la ventana fija común de shared. */
@Component
class DraftRateLimit {

    static final int PER_MINUTE = 30;
    private static final Duration WINDOW = Duration.ofMinutes(1);

    private final FixedWindowLimit limit;

    DraftRateLimit(FixedWindowLimit limit) {
        this.limit = limit;
    }

    /** Cuenta una escritura de la persona; si superó el límite del minuto devuelve los segundos de espera. */
    OptionalLong take(UUID userId) {
        return limit.take("ai", "draft:" + userId, PER_MINUTE, WINDOW);
    }
}
