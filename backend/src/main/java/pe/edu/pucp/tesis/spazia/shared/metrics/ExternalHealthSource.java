package pe.edu.pucp.tesis.spazia.shared.metrics;

import java.time.Instant;
import java.util.List;
import java.util.OptionalDouble;

/**
 * Estado que vive fuera del proceso: alarmas de CloudWatch y sonda externa (D-19). Un adaptador de AWS la implementa; mientras no
 * exista, rige {@link #unavailable()} y la vista muestra «sin dato».
 */
public interface ExternalHealthSource {

    record Alarm(String name, String state, Instant since) {}

    record Probe(Instant lastOkAt, String status) {}

    List<Alarm> alarms();

    Probe probe();

    /** Disponibilidad de la API vista por la sonda en 7 días (RNF-08 c), de 0 a 1; vacío sin dato suficiente. */
    OptionalDouble availability7d();

    static ExternalHealthSource unavailable() {
        return new ExternalHealthSource() {
            @Override
            public List<Alarm> alarms() {
                return List.of();
            }

            @Override
            public Probe probe() {
                return new Probe(null, "unknown");
            }

            @Override
            public OptionalDouble availability7d() {
                return OptionalDouble.empty();
            }
        };
    }
}
