package pe.edu.pucp.tesis.spazia.space;

import java.time.ZoneId;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

/**
 * Consulta del espacio para otros módulos (modules.md §2): variables habilitadas, zona horaria y zonas de conteo. La ingesta la usa
 * en cada mensaje, así que el catálogo cambia sin desplegar código (FE-82, SPEC-006 R17).
 */
public interface SpaceDirectory {

    /** Variables habilitadas del espacio, por código del catálogo. */
    Map<String, EnabledVariable> enabledVariables(UUID spaceId);

    /** Zona horaria IANA del espacio; el día civil de los agregados diarios se cuenta en ella. */
    ZoneId timezone(UUID spaceId);

    /** Si la zona de conteo pertenece al espacio (cualquier versión). */
    boolean zoneBelongs(UUID spaceId, UUID zoneId);

    /** Nombre visible del espacio, para redactar textos sobre él. */
    String name(UUID spaceId);

    /** Perfil del espacio; vacío si no existe. */
    Optional<SpaceProfile> profile(UUID spaceId);

    /** Unidad de medida de una variable del catálogo, por su identificador. */
    String variableUnit(short variableId);

    /** Si la variable del catálogo la mide un sensor ambiental (no la cámara); un código desconocido responde {@code false}. */
    boolean isSensorVariable(String code);
}
