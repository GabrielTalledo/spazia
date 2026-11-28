package pe.edu.pucp.tesis.spazia.identity;

import java.util.List;
import java.util.Set;
import java.util.UUID;

/** Puerto de espacios favoritos de la persona (SPEC-021 §2.2, FE-29); lo usa notification para la audiencia de avisos. */
public interface FavoriteSpaces {

    List<UUID> favoritesOf(UUID userId);

    /** Usuarios activos con el espacio como favorito (audiencia FE-29). */
    Set<UUID> usersFavoriting(UUID spaceId);
}
