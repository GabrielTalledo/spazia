package pe.edu.pucp.tesis.spazia.assistant.internal.chat;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;

/** Acumulado de un turno del asistente: pasos, herramientas, costo y si su respuesta puede reutilizarse (SPEC-019 R13). */
final class TurnState {

    final String promptVersion;
    final List<String> tools = new ArrayList<>();
    final List<String> resultIds = new ArrayList<>();
    final List<ResponseCache.Call> calls = new ArrayList<>();
    final List<Object> data = new ArrayList<>();
    BigDecimal cost = BigDecimal.ZERO;
    int steps;
    int tokens;
    boolean billed;
    boolean unauthorized;
    boolean cacheable = true;
    /** Alguna herramienta devolvió texto libre: desde el paso siguiente no se ofrecen T-20 a T-24 (SPEC-028 R18). */
    boolean freeText;
    String model;

    TurnState(String promptVersion) {
        this.promptVersion = promptVersion;
    }
}
