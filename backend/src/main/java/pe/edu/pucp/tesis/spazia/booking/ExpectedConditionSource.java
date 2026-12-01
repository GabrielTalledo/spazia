package pe.edu.pucp.tesis.spazia.booking;

import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Puerto con el que {@code booking} pide la condición esperada de una franja a quien conozca el perfil histórico (FE-01). Lo implementa
 * {@code telemetry} cuando publique ese perfil; sin implementación, la disponibilidad responde «datos insuficientes» (NE-04).
 */
public interface ExpectedConditionSource {

    ExpectedCondition expected(UUID spaceId, Instant startsAt, Instant endsAt);

    /** Valores vigentes de las variables habilitadas (CAMBIO-021); vacío si la implementación no los conoce. */
    default List<CurrentCondition> current(UUID spaceId) {
        return List.of();
    }
}
