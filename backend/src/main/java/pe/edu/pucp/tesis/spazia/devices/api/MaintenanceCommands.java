package pe.edu.pucp.tesis.spazia.devices.api;

import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;
import tools.jackson.databind.JsonNode;

/**
 * Comandos acotados de una sesión de mantenimiento (SPEC-030 §2.2 y §2.3, ADR-0025, INV-06): solo la lista cerrada, sin consola,
 * túnel ni argumentos libres. operations lleva la sesión, su tope y su auditoría; devices valida contra el catálogo, firma el destino
 * ({@code node_id} del tópico), envía por la cola de órdenes vigente y guarda el resultado del acuse.
 */
public interface MaintenanceCommands {

    /**
     * Envía el comando con los campos de la sesión ({@code session_id}, {@code session_expires_at}) que el nodo comprueba; lanza
     * {@link Rejected} (400 parámetro fuera de esquema o variable no ambiental, 409 nodo dado de baja o sin conexión) sin enviar nada.
     * {@code onInsert} recibe el identificador en la transacción que guarda la orden, antes de publicarla (auditoría, R12).
     */
    UUID send(UUID nodeId, Type type, JsonNode params, UUID sessionId, Instant sessionExpiresAt, UUID actorId, Consumer<UUID> onInsert);

    /**
     * Vence, en la transacción en curso, las órdenes de la sesión que el nodo aún no recibió (código {@code session_ended}); se llama
     * al cerrar o vencer la sesión para que nada quede en cola (ADR-0025). Devuelve cuántas venció.
     */
    int cancelPending(UUID sessionId);

    /** Comandos de la sesión por creación ascendente, con su resultado. */
    List<CommandView> list(UUID sessionId);

    /** Nodo destino con su asignación vigente; vacío si no existe. */
    Optional<Target> target(UUID nodeId);

    /** Lista cerrada de la sesión con las claves de parámetros que admite cada tipo en la API (MaintenanceCommandRequest). */
    enum Type {
        DIAG_SYSTEM_STATUS("diag_system_status"),
        DIAG_SERVICE_STATUS("diag_service_status", "service"),
        DIAG_NETWORK("diag_network"),
        DIAG_QUEUE_STATUS("diag_queue_status"),
        DIAG_TAIL_LOGS("diag_tail_logs", "service", "lines", "level"),
        DIAG_SENSOR_READ("diag_sensor_read", "variable"),
        DIAG_CLOCK("diag_clock"),
        RESTART_SERVICE("restart_service"),
        SYNC_TIME("sync_time"),
        FLUSH_QUEUE("flush_queue");

        private final String wire;
        private final Set<String> paramKeys;

        Type(String wire, String... paramKeys) {
            this.wire = wire;
            this.paramKeys = Set.of(paramKeys);
        }

        public String wire() {
            return wire;
        }

        /** Claves exactas de {@code params}: ni más ni menos (additionalProperties false). */
        public Set<String> paramKeys() {
            return paramKeys;
        }

        public static Optional<Type> of(String wire) {
            return Arrays.stream(values()).filter(t -> t.wire.equals(wire)).findFirst();
        }
    }

    /** Nodo destino; {@code spaceId} nulo si no está asignado; {@code offline} si el enlace figura caído. */
    record Target(UUID nodeId, String name, String status, boolean offline, UUID spaceId, String spaceName) {
    }

    /** Comando de la sesión; {@code ackedAt} es el acuse final del nodo y {@code result} el diagnóstico (o nulo). */
    record CommandView(UUID commandId, String type, String state, Instant createdAt, Instant ackedAt, JsonNode result, String code) {
    }

    /** Rechazo sin efecto: estado HTTP, código estable (o nulo), campo (o nulo) y mensaje humano. */
    final class Rejected extends RuntimeException {
        private final int status;
        private final String code;
        private final String field;

        public Rejected(int status, String code, String field, String message) {
            super(message);
            this.status = status;
            this.code = code;
            this.field = field;
        }

        public int status() {
            return status;
        }

        public String code() {
            return code;
        }

        public String field() {
            return field;
        }
    }
}
