package pe.edu.pucp.tesis.spazia.devices.internal;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Collection;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;
import pe.edu.pucp.tesis.spazia.devices.PublicNodeDirectory;

/** Nodos asignados con un identificador derivado por SHA-256, estable y distinto del que usa el dispositivo (ADR-0031). */
@Component
class JdbcPublicNodeDirectory implements PublicNodeDirectory {

    private final JdbcClient jdbc;

    JdbcPublicNodeDirectory(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    @Override
    public List<PublicNode> assigned(Collection<UUID> spaceIds) {
        if (spaceIds.isEmpty()) {
            return List.of();
        }
        return jdbc.sql("""
                        SELECT node_id, space_id, row_number() OVER (ORDER BY space_id) AS number
                        FROM node_assignment WHERE space_id IN (:spaces) AND valid @> now()
                        ORDER BY space_id""")
                .param("spaces", spaceIds)
                .query((rs, i) -> new PublicNode(opaque(rs.getObject(1, UUID.class)), rs.getObject(2, UUID.class), rs.getInt(3)))
                .list();
    }

    private static String opaque(UUID node) {
        try {
            byte[] hash = MessageDigest.getInstance("SHA-256").digest(("sta-thing:" + node).getBytes(StandardCharsets.UTF_8));
            return "n-" + HexFormat.of().formatHex(hash, 0, 12);
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException(e);
        }
    }
}
