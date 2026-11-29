package pe.edu.pucp.tesis.spazia.assistant.api;

import java.util.UUID;

/**
 * Redacción asistida de avisos (SPEC-028 R9 y R10, FE-73): notification pide un borrador y lo guarda como {@code draft} con
 * origen {@code assistant}; nunca publica. Con el interruptor {@code ai} apagado devuelve la plantilla sin llamar al modelo.
 */
public interface NoticeDrafts {

    /** Borrador para el espacio a partir de la intención escrita por la persona (1 a 500 caracteres). */
    Draft draft(UUID actorId, UUID spaceId, String intent);

    /** Título y cuerpo propuestos; {@code assisted} es falso si se usó la plantilla de respaldo. */
    record Draft(String title, String body, boolean assisted) {
    }
}
