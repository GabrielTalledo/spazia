package pe.edu.pucp.tesis.spazia.assistant.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;

/**
 * Guardado de borradores de aviso redactados con el asistente (SPEC-028 §2.2, R9, FE-73, INV-09): SPI que implementa notification;
 * solo inserta un {@code notice} en {@code draft} con origen {@code assistant}, nunca publica ni envía. La lectura del pedido
 * ({@code AssistantDraftRequest}) también vive en notification, con el mismo lector que {@code create_notice} de T-21 y las reglas de
 * audiencia del formulario de avisos (SPEC-021 R4, R5), para que un borrador nunca admita lo que el formulario rechaza.
 */
public interface NoticeDrafts {

    /** Valida el cuerpo de {@code createAssistantDraft} en el espacio, sin escribir: 400 por campo o 404 si el cierre no es del espacio. */
    Reading read(UUID spaceId, Map<String, Object> body);

    /** Guarda el borrador en el espacio a nombre de {@code authorId} y devuelve su referencia. */
    DraftRef createDraft(UUID spaceId, UUID authorId, DraftContent content);

    /** Pedido leído: el hecho si es válido, o el estado HTTP y los problemas por campo. */
    record Reading(DraftFact fact, int status, List<FieldIssue> issues) {
        public boolean ok() {
            return issues.isEmpty();
        }
    }

    /**
     * Hecho validado: tipo, resumen, intervalo opcional del hecho, cierre opcional y audiencia ({@code space_users} o
     * {@code reservation_range} con su periodo de hasta 31 días).
     */
    record DraftFact(String kind, String summary, Instant startsAt, Instant endsAt, UUID closureId, String audienceKind,
                     Instant audienceFrom, Instant audienceTo) {
    }

    /**
     * Contenido del borrador: {@code kind} ∈ info, closure, maintenance, event; {@code audienceKind} ∈ space_users,
     * reservation_range (con su intervalo) o nulo; {@code closureId} opcional.
     */
    record DraftContent(String kind, String title, String body, String audienceKind, Instant audienceFrom, Instant audienceTo,
                        UUID closureId) {
    }

    /** Aviso guardado en borrador. */
    record DraftRef(UUID noticeId) {
    }
}
