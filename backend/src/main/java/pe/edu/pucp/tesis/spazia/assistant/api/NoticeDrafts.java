package pe.edu.pucp.tesis.spazia.assistant.api;

import java.time.Instant;
import java.util.UUID;

/**
 * Guardado de borradores de aviso redactados con el asistente (SPEC-028 §2.2, R9, FE-73, INV-09): SPI que implementa notification;
 * solo inserta un {@code notice} en {@code draft} con origen {@code assistant}, nunca publica ni envía.
 */
public interface NoticeDrafts {

    /** Guarda el borrador en el espacio a nombre de {@code authorId} y devuelve su referencia. */
    DraftRef createDraft(UUID spaceId, UUID authorId, DraftContent content);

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
