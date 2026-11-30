package pe.edu.pucp.tesis.spazia.space.internal.templates;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Tabla {@code space_template} (SPEC-030 §2.4, FE-81): plantillas globales de la plataforma. Cada edición sube {@code version} en el
 * mismo {@code UPDATE}; las plantillas no se borran, se archivan (R7).
 */
@Component
class TemplateStore {

    /** Fila de la plantilla; {@code profile} es el JSON del perfil tal como se guardó. */
    record Row(UUID templateId, String name, String templateKind, String description, String profile, int version, String status,
               boolean system, Instant updatedAt) {
    }

    private static final String COLUMNS = """
            template_id, name, template_kind, description, profile::text, version, status, system, updated_at""";

    private final JdbcClient jdbc;

    TemplateStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static Row map(ResultSet rs, int i) throws SQLException {
        return new Row(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4), rs.getString(5), rs.getInt(6),
                rs.getString(7), rs.getBoolean(8), rs.getTimestamp(9).toInstant());
    }

    Optional<Row> find(UUID templateId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM space_template WHERE template_id = ?").param(templateId).query(TemplateStore::map)
                .optional();
    }

    /** Como {@link #find}, con la fila bloqueada hasta el fin de la transacción (edición y archivo concurrentes). */
    Optional<Row> lock(UUID templateId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM space_template WHERE template_id = ? FOR UPDATE").param(templateId)
                .query(TemplateStore::map).optional();
    }

    /** Plantillas por nombre; {@code status} nulo no filtra. Son pocas (globales), sin paginar. */
    List<Row> list(String status) {
        return jdbc.sql("SELECT " + COLUMNS + " " + """
                         FROM space_template WHERE CAST(:status AS text) IS NULL OR status = :status ORDER BY lower(name), template_id""")
                .param("status", status).query(TemplateStore::map).list();
    }

    void insert(Row r, UUID actorId) {
        jdbc.sql("""
                INSERT INTO space_template (template_id, name, template_kind, description, profile, status, updated_by)
                VALUES (?, ?, ?, ?, CAST(? AS jsonb), ?, ?)""")
                .param(r.templateId()).param(r.name()).param(r.templateKind()).param(r.description()).param(r.profile())
                .param(r.status()).param(actorId).update();
    }

    /** Guarda la edición y sube la versión en 1 solo si la plantilla sigue activa; devuelve si cambió. */
    boolean update(Row r, UUID actorId) {
        return jdbc.sql("""
                UPDATE space_template SET name = ?, description = ?, profile = CAST(? AS jsonb), status = ?, version = version + 1,
                       updated_by = ?, updated_at = now()
                WHERE template_id = ? AND status = 'active'""")
                .param(r.name()).param(r.description()).param(r.profile()).param(r.status()).param(actorId).param(r.templateId())
                .update() > 0;
    }

    /** Códigos del catálogo técnico de variables (las únicas que un perfil puede activar). */
    Set<String> catalogCodes() {
        return new HashSet<>(jdbc.sql("SELECT code FROM variable_catalog").query(String.class).list());
    }
}
