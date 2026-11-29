package pe.edu.pucp.tesis.spazia.devices;

/**
 * SPI de entrega por tipo de mensaje (DLT-026, modules.md §4): {@code telemetry} y {@code occupancy} lo implementan; el resto vive en
 * {@code devices}. Corre dentro de la transacción del mensaje; lanzar una excepción deshace todo y el mensaje no se borra de la cola.
 */
public interface NodeMessageHandler {

    /** Tipo de mensaje que maneja: {@code readings}, {@code occupancy}, {@code heartbeat}, {@code event}, {@code ack}, {@code presence}, {@code validation} o {@code csr}. */
    String kind();

    /** Si el mensaje no debe reintentarse, lanza {@link RejectedMessageException}. */
    HandlerResult handle(NodeMessage message);
}
