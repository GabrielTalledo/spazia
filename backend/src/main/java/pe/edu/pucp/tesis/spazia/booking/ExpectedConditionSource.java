package pe.edu.pucp.tesis.spazia.booking;

import java.time.Instant;
import java.util.UUID;

/**
 * Puerto con el que {@code booking} pide la condición esperada de una franja a quien conozca el perfil histórico (FE-01). Lo implementa
 * {@code telemetry} cuando publique ese perfil; sin implementación, la disponibilidad responde «datos insuficientes» (NE-04).
 */
public interface ExpectedConditionSource {

    ExpectedCondition expected(UUID spaceId, Instant startsAt, Instant endsAt);
}
