package pe.edu.pucp.tesis.spazia.identity;

import java.time.Instant;
import java.util.UUID;

/** Evento: un administrador cambió un interruptor de plataforma (SPEC-019 §2.4); invalida cachés de los consumidores. */
public record FeatureSwitchChanged(FeatureSwitch key, boolean enabled, UUID changedBy, Instant changedAt) {
}
