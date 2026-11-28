package pe.edu.pucp.tesis.spazia.shared;

import java.util.Collection;
import java.util.Map;
import java.util.UUID;

/**
 * Nombre visible de las personas para los módulos que muestran quién creó algo (FE-66) sin leer {@code app_user} ni depender de
 * {@code identity}, que la implementa.
 */
public interface UserNames {

    /** Nombres por identificador; una persona que no existe no aparece. */
    Map<UUID, String> displayNames(Collection<UUID> userIds);
}
