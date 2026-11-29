package pe.edu.pucp.tesis.spazia.assistant.api;

import java.time.Instant;
import java.util.Map;
import java.util.UUID;

/**
 * SPI de acciones propuestas (SPEC-028 R11 a R17, INV-09): cada módulo destino registra un manejador por tipo de acción; el
 * asistente solo valida, guarda la propuesta y, al confirmar la persona, llama a {@link #execute} con su identidad. Así la
 * dependencia queda invertida (el destino depende de assistant::api, no al revés) y CP-03 no ve ciclos.
 */
public interface ProposedActionHandler {

    /** Tipo de acción que atiende este manejador. */
    ActionKind kind();

    /** Validación previa sin efecto; lanza {@link ActionRejected} con la causa si hay impedimento. */
    Preview preview(ActionRequest request);

    /** Ejecuta el efecto con la identidad de quien confirma, tras revalidar; lanza {@link ActionRejected} si ya no procede. */
    Outcome execute(ActionRequest request);

    /** Tipos de acción; el código coincide con {@code ai_proposed_action.kind}. */
    enum ActionKind {
        NOTICE("notice"),
        WORK_ITEM("work_item"),
        DISPLAY_MESSAGE("display_message"),
        RESERVATION_CREATE("reservation_create"),
        RESERVATION_CANCEL("reservation_cancel"),
        SPACE_CLOSURE("space_closure");

        private final String code;

        ActionKind(String code) {
            this.code = code;
        }

        public String code() {
            return code;
        }
    }

    /** Solicitud: actor, espacio y parámetros ya validados contra el esquema de la herramienta (forma canónica). */
    record ActionRequest(UUID actorId, UUID spaceId, Map<String, Object> params, Instant now) {
    }

    /** Resumen legible para la tarjeta: verbo, consecuencias y personas afectadas (sin identificadores). */
    record Preview(String verb, String consequences, int affectedPeople) {
    }

    /** Resultado: tipo ({@code ai_proposed_action.result_kind}) y referencia del recurso creado o modificado. */
    record Outcome(String resultKind, UUID resultRef) {
    }

    /** Rechazo de dominio con código ({@code ai_proposed_action.failure_code}) y mensaje humano. */
    final class ActionRejected extends RuntimeException {

        private final String failureCode;

        public ActionRejected(String failureCode, String humanMessage) {
            super(humanMessage);
            this.failureCode = failureCode;
        }

        public String failureCode() {
            return failureCode;
        }
    }
}
