package pe.edu.pucp.tesis.spazia.shared;

import java.util.Optional;

/**
 * Convierte el identificador opaco de la cookie {@value #COOKIE} en el actor de la petición (SPEC-003 R10, 03 D-09). La cadena web de
 * {@code shared} la invoca sin conocer a {@code identity}, que la implementa; sin sesión vigente devuelve vacío y responde 401.
 */
public interface SessionResolver {

    String COOKIE = "__Host-session";

    Optional<Actor> resolve(String sessionToken);
}
