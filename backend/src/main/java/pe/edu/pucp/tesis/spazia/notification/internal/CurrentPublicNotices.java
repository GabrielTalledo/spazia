package pe.edu.pucp.tesis.spazia.notification.internal;

import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.assistant.api.CurrentNotices;

/** Avisos publicados, vigentes y dirigidos a todo público, para la respuesta «¿Conviene ir ahora?» (CAMBIO-019). */
@Component
class CurrentPublicNotices implements CurrentNotices {

    private final JdbcClient jdbc;

    CurrentPublicNotices(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<String> publicTitles(UUID spaceId) {
        return jdbc.sql("""
                        SELECT title FROM notice
                         WHERE space_id = ? AND status = 'published' AND audience_kind IS NULL
                           AND (expires_at IS NULL OR expires_at > now())
                         ORDER BY published_at DESC
                         LIMIT 3
                        """)
                .param(spaceId)
                .query(String.class)
                .list();
    }
}
