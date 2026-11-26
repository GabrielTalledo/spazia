package pe.edu.pucp.tesis.spazia.space.internal;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Tabla {@code space_photo} (D-22, data-model §3.1): estados {@code pending}, {@code processing}, {@code ready} y {@code failed}. */
@Component
class PhotoStore {

    record Row(UUID photoId, UUID spaceId, int position, String objectKey, String thumbKey, String mediumKey, String contentType,
               int sizeBytes, String altText, String status, Instant uploadExpiresAt) {
    }

    private static final String COLUMNS = """
            space_photo_id, space_id, position, object_key, thumb_key, medium_key, content_type, size_bytes, alt_text, status,
            upload_expires_at
            """;

    private final JdbcClient jdbc;

    PhotoStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    private static Row map(java.sql.ResultSet rs, int i) throws java.sql.SQLException {
        java.sql.Timestamp exp = rs.getTimestamp(11);
        return new Row(rs.getObject(1, UUID.class), rs.getObject(2, UUID.class), rs.getInt(3), rs.getString(4), rs.getString(5),
                rs.getString(6), rs.getString(7), rs.getInt(8), rs.getString(9), rs.getString(10), exp == null ? null : exp.toInstant());
    }

    Optional<Row> find(UUID spaceId, UUID photoId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM space_photo WHERE space_id = ? AND space_photo_id = ?")
                .param(spaceId).param(photoId).query(PhotoStore::map).optional();
    }

    List<Row> list(UUID spaceId, boolean onlyReady) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM space_photo WHERE space_id = ? AND (NOT ? OR status = 'ready') ORDER BY position")
                .param(spaceId).param(onlyReady).query(PhotoStore::map).list();
    }

    /** Serializa las altas del mismo espacio para que la posición y el tope de la galería no se crucen. */
    void lockSpace(UUID spaceId) {
        jdbc.sql("SELECT pg_advisory_xact_lock(hashtextextended(?, 1))").param(spaceId.toString()).query().listOfRows();
    }

    /** Fotos que ocupan lugar en la galería: las listas, las en proceso y las pendientes que aún no vencen. */
    int countActive(UUID spaceId) {
        return jdbc.sql("""
                SELECT count(*) FROM space_photo WHERE space_id = ?
                  AND (status IN ('ready', 'processing') OR (status = 'pending' AND upload_expires_at > now()))
                """).param(spaceId).query(Integer.class).single();
    }

    int nextPosition(UUID spaceId) {
        return jdbc.sql("SELECT COALESCE(max(position), 0) + 1 FROM space_photo WHERE space_id = ?").param(spaceId)
                .query(Integer.class).single();
    }

    void insertPending(UUID photoId, UUID spaceId, int position, String key, String contentType, long size, String alt,
                       Instant expires) {
        jdbc.sql("""
                INSERT INTO space_photo (space_photo_id, space_id, position, object_key, content_type, size_bytes, alt_text, status,
                                         upload_expires_at)
                VALUES (?, ?, ?, ?, ?, ?, ?, 'pending', ?)
                """).param(photoId).param(spaceId).param(position).param(key).param(contentType).param((int) size).param(alt)
                .param(java.sql.Timestamp.from(expires)).update();
    }

    /** Pasa de {@code pending} a {@code processing}; falso si otra confirmación se adelantó. */
    boolean markProcessing(UUID photoId) {
        return jdbc.sql("UPDATE space_photo SET status = 'processing' WHERE space_photo_id = ? AND status = 'pending'")
                .param(photoId).update() == 1;
    }

    void markReady(UUID photoId, int width, int height, String thumbKey, String mediumKey) {
        jdbc.sql("""
                UPDATE space_photo SET status = 'ready', width = ?, height = ?, thumb_key = ?, medium_key = ?, object_key = ?
                WHERE space_photo_id = ?
                """).param(width).param(height).param(thumbKey).param(mediumKey).param(mediumKey).param(photoId).update();
    }

    void markFailed(UUID photoId) {
        jdbc.sql("UPDATE space_photo SET status = 'failed' WHERE space_photo_id = ?").param(photoId).update();
    }

    void delete(UUID photoId) {
        jdbc.sql("DELETE FROM space_photo WHERE space_photo_id = ?").param(photoId).update();
    }

    /** Identificadores de las fotos confirmadas cuyo procesamiento falta: se reconstruye desde la base (INV-13). */
    List<UUID> processingIds() {
        return jdbc.sql("SELECT space_photo_id FROM space_photo WHERE status = 'processing'").query(UUID.class).list();
    }

    List<Row> expiredPending() {
        return jdbc.sql("SELECT " + COLUMNS + " FROM space_photo WHERE status = 'pending' AND upload_expires_at < now()")
                .query(PhotoStore::map).list();
    }

    Optional<Row> findAny(UUID photoId) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM space_photo WHERE space_photo_id = ?").param(photoId).query(PhotoStore::map)
                .optional();
    }
}
