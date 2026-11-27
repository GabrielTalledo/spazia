package pe.edu.pucp.tesis.spazia.shared.metrics;

import java.util.OptionalLong;

/**
 * Cifras que solo conoce otro módulo (nodos y bandeja de salida). Un módulo la implementa como bean; sin implementación, la
 * métrica queda en {@code null} y nunca en 0 (INV-03).
 */
public interface PlatformSignals {

    OptionalLong nodesOnline();

    OptionalLong nodesTotal();

    OptionalLong outboxPending();
}
