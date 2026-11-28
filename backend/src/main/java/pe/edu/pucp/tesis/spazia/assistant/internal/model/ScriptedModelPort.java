package pe.edu.pucp.tesis.spazia.assistant.internal.model;

import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;

/**
 * Proveedor guionado, sin red ni gasto, solo para los perfiles de prueba y local (DPR-036). Sin guion responde un texto sin cifras;
 * las pruebas instalan su propio guion.
 */
public class ScriptedModelPort implements ModelPort {

    private static final Function<ModelRequest, ModelResponse> DEFAULT = request -> new ModelResponse(
            List.of(new Text("Puedo ayudarte con las condiciones, la disponibilidad y los eventos del espacio.")),
            StopReason.END_TURN, new Usage(500, 40, 0, 0), "scripted");

    private volatile Function<ModelRequest, ModelResponse> script = DEFAULT;
    private final AtomicInteger calls = new AtomicInteger();

    public void script(Function<ModelRequest, ModelResponse> next) {
        this.script = next == null ? DEFAULT : next;
        calls.set(0);
    }

    public int calls() {
        return calls.get();
    }

    @Override
    public ModelResponse complete(ModelRequest request) {
        calls.incrementAndGet();
        return script.apply(request);
    }
}
