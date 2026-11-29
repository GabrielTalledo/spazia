package pe.edu.pucp.tesis.spazia.assistant.internal.tools;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import pe.edu.pucp.tesis.spazia.assistant.internal.model.ModelPort;

/**
 * Herramientas que solo proponen (T-21 a T-24, SPEC-028 R11 a R14, INV-09): las implementa {@code actions}; ninguna confirma ni
 * ejecuta. {@link #HELD} son las que se retiran del turno en cuanto entra texto libre de terceros (R18, CP-44).
 */
public interface ProposalPort {

    /** T-20 a T-24 por nombre. */
    Set<String> HELD = Set.of("draft_announcement", "propose_action", "propose_reservation", "propose_reservation_cancellation",
            "propose_space_closure");

    boolean handles(String toolName);

    /** Definiciones para el modelo según el rol de la sesión (INV-05). */
    List<ModelPort.ToolDefinition> definitions(String role);

    /** Crea la propuesta pendiente o explica por qué no; {@code spaceId} es el espacio revalidado. */
    Result propose(ToolExecutor.Context ctx, String toolName, Map<String, Object> input);

    /**
     * Salida {@code ToolOutProposeAction} o el error con el que responde la herramienta: el código y, para que el modelo explique la
     * causa (R12, R19), un mensaje humano que escribe el servidor.
     */
    record Result(Map<String, Object> data, String error, String message, boolean blocked, UUID spaceId) {
    }
}
