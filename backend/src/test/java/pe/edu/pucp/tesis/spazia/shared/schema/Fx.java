package pe.edu.pucp.tesis.spazia.shared.schema;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.util.UUID;

/**
 * Utilidades de las pruebas de esquema (SPEC-001, SPEC-006): ejecutar SQL, contar y crear filas mínimas válidas.
 * Solo usa las sentencias del modelo de datos; no hay servicios del núcleo en este lote.
 */
final class Fx {

    private Fx() {
    }

    /** Ejecuta una sentencia con parámetros y devuelve las filas afectadas. */
    static int exec(Connection c, String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, args);
            return ps.executeUpdate();
        }
    }

    /** Ejecuta una sentencia que puede devolver resultado (SELECT de función, CALL) y lo descarta. */
    static void run(Connection c, String sql) throws SQLException {
        try (java.sql.Statement s = c.createStatement()) {
            s.execute(sql);
        }
    }

    static long count(Connection c, String sql, Object... args) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, args);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getLong(1);
            }
        }
    }

    static <T> T one(Connection c, String sql, Object[] args, Class<T> type) throws SQLException {
        try (PreparedStatement ps = c.prepareStatement(sql)) {
            bind(ps, args);
            try (ResultSet rs = ps.executeQuery()) {
                rs.next();
                return rs.getObject(1, type);
            }
        }
    }

    /** SQLSTATE de la falla de una sentencia, o {@code null} si no falló. */
    static String sqlState(SqlAction action) {
        try {
            action.run();
            return null;
        } catch (SQLException e) {
            return e.getSQLState();
        }
    }

    @FunctionalInterface
    interface SqlAction {
        void run() throws SQLException;
    }

    private static void bind(PreparedStatement ps, Object[] args) throws SQLException {
        for (int i = 0; i < args.length; i++) {
            ps.setObject(i + 1, args[i]);
        }
    }

    /** Espacio mínimo válido; devuelve su id. */
    static UUID space(Connection c) throws SQLException {
        UUID id = UUID.randomUUID();
        exec(c, "INSERT INTO space (space_id, name, slug, kind, capacity, opening_hours, color, public_data_enabled, status) "
                + "VALUES (?, 'Cancha', ?, 'court', 20, '{}'::jsonb, '#112233', false, 'active')",
                id, id.toString().replace("-", "").substring(0, 10));
        return id;
    }

    /** Habilita la variable del catálogo (1 a 4) en el espacio. */
    static void variable(Connection c, UUID space, int variableId) throws SQLException {
        exec(c, "INSERT INTO space_variable (space_id, variable_id, enabled) VALUES (?, ?, true)", space, (short) variableId);
    }

    static UUID zone(Connection c, UUID space) throws SQLException {
        UUID id = UUID.randomUUID();
        exec(c, "INSERT INTO zone (zone_id, space_id, name, version, polygon_px, active) VALUES (?, ?, 'Z', 1, '[]'::jsonb, true)",
                id, space);
        return id;
    }

    static UUID node(Connection c) throws SQLException {
        UUID id = UUID.randomUUID();
        exec(c, "INSERT INTO node (node_id, thing_name, hardware_model, has_camera, is_emulated, status, agent_version, config_version) "
                + "VALUES (?, ?, 'rpi5', false, true, 'active', '1.0.0', 1)", id, id.toString());
        return id;
    }

    static UUID user(Connection c, String role) throws SQLException {
        UUID id = UUID.randomUUID();
        exec(c, "INSERT INTO app_user (app_user_id, issuer, subject, email, display_name, avatar_color, role, status) "
                + "VALUES (?, 'iss', ?, ?, 'Persona', '#aabbcc', ?, 'active')", id, id.toString(), id + "@example.org", role);
        return id;
    }

    /** Franja activa de calendario en el espacio, entre dos instantes ISO. */
    static UUID slot(Connection c, UUID space, String from, String to, String kind) throws SQLException {
        UUID id = UUID.randomUUID();
        exec(c, "INSERT INTO calendar_slot (calendar_slot_id, space_id, slot, kind, status) "
                + "VALUES (?, ?, tstzrange(?::timestamptz, ?::timestamptz), ?, 'active')", id, space, from, to, kind);
        return id;
    }
}
