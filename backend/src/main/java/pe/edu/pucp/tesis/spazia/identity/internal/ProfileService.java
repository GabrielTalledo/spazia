package pe.edu.pucp.tesis.spazia.identity.internal;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Perfil propio del contrato ({@code Me}, FE-107): rol y espacios leídos de la base en cada petición (SPEC-003 R10). */
@Component
class ProfileService {

    private final JdbcClient jdbc;

    ProfileService(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    Optional<Map<String, Object>> me(UUID userId) {
        return jdbc.sql("""
                SELECT u.display_name, u.email, u.role, u.status,
                       EXISTS (SELECT 1 FROM totp_factor t WHERE t.app_user_id = u.app_user_id AND t.confirmed_at IS NOT NULL)
                FROM app_user u WHERE u.app_user_id = ?
                """).param(userId).query((rs, i) -> {
                    Map<String, Object> m = new LinkedHashMap<>();
                    m.put("user_id", userId);
                    m.put("display_name", rs.getString(1));
                    m.put("email", rs.getString(2));
                    m.put("role", rs.getString(3));
                    m.put("totp_enabled", rs.getBoolean(5));
                    m.put("account_status", "pending".equals(rs.getString(4)) ? "pending" : "active");
                    return m;
                }).optional().map(m -> {
                    List<UUID> spaces = jdbc.sql("SELECT space_id FROM space_assignment WHERE app_user_id = ? ORDER BY space_id")
                            .param(userId).query(UUID.class).list();
                    m.put("space_ids", spaces);
                    return m;
                });
    }
}
