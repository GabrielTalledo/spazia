package pe.edu.pucp.tesis.spazia.assistant.internal.model;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/**
 * Proveedor guionado, sin red ni gasto, solo para los perfiles de prueba y local (DPR-036). Sin guion responde un texto sin cifras;
 * las pruebas instalan su propio guion. El clasificador de intención tiene guion y contador aparte (por omisión, en alcance), para
 * que los guiones del chat sigan contando solo los pasos del bucle.
 */
public class ScriptedModelPort implements ModelPort {

    private static final Function<ModelRequest, ModelResponse> DEFAULT = request -> new ModelResponse(
            List.of(new Text("Puedo ayudarte con las condiciones, la disponibilidad y los eventos del espacio.")),
            StopReason.END_TURN, new Usage(500, 40, 0, 0), "scripted");
    private static final Function<ModelRequest, ModelResponse> IN_SCOPE = request -> new ModelResponse(
            List.of(new Text("{\"intent\":\"in_scope\",\"reason\":\"consulta del espacio\"}")), StopReason.END_TURN,
            new Usage(300, 12, 0, 0), "scripted");

    private volatile Function<ModelRequest, ModelResponse> script = DEFAULT;
    private volatile Function<ModelRequest, ModelResponse> intentScript = IN_SCOPE;
    private final AtomicInteger calls = new AtomicInteger();
    private final AtomicInteger intentCalls = new AtomicInteger();

    public void script(Function<ModelRequest, ModelResponse> next) {
        this.script = next == null ? DEFAULT : next;
        this.intentScript = IN_SCOPE;
        calls.set(0);
        intentCalls.set(0);
    }

    public void scriptIntent(Function<ModelRequest, ModelResponse> next) {
        this.intentScript = next == null ? IN_SCOPE : next;
    }

    public int calls() {
        return calls.get();
    }

    public int intentCalls() {
        return intentCalls.get();
    }

    @Override
    public ModelResponse complete(ModelRequest request) {
        if (request.purpose() == Purpose.INTENT) {
            intentCalls.incrementAndGet();
            return intentScript.apply(request);
        }
        calls.incrementAndGet();
        return script.apply(request);
    }
}
