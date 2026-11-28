package pe.edu.pucp.tesis.spazia.identity.internal;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;
import pe.edu.pucp.tesis.spazia.identity.FavoriteSpaces;

/**
 * Consulta de {@code favorite_space} para otros módulos (SPEC-021 §2.2, FE-29): los favoritos de una persona en su orden y quiénes
 * tienen un espacio como favorito, solo cuentas {@code active}. La segunda usa {@code ix_favorite_space_space}.
 */
@Service
class FavoriteSpaceQueries implements FavoriteSpaces {

    private final JdbcClient jdbc;

    FavoriteSpaceQueries(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<UUID> favoritesOf(UUID userId) {
        return jdbc.sql("SELECT space_id FROM favorite_space WHERE app_user_id = ? ORDER BY position").param(userId).query(UUID.class)
                .list();
    }

    @Override
    public Set<UUID> usersFavoriting(UUID spaceId) {
        return new LinkedHashSet<>(jdbc.sql("""
                        SELECT f.app_user_id FROM favorite_space f JOIN app_user u ON u.app_user_id = f.app_user_id
                         WHERE f.space_id = ? AND u.status = 'active'
                         ORDER BY f.created_at, f.app_user_id
                        """)
                .param(spaceId).query(UUID.class).list());
    }
}
