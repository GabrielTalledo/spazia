package pe.edu.pucp.tesis.spazia.operations.internal.maintenance;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.LocalDate;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/**
 * Acceso a {@code maintenance_plan_item} (FE-18, SPEC-024 R15). Toda consulta lleva su ámbito (SD-07): un espacio, servido por
 * {@code ix_maintenance_plan_item_space}, o el plan general ({@code space_id} nulo), de pocas filas. Un ítem de otro ámbito no existe.
 */
@Component
class MaintenancePlanStore {

    record PlanItem(UUID planItemId, UUID spaceId, String title, String description, String asset, int everyDays, LocalDate nextDue,
                    boolean active) {
    }

    private final JdbcClient jdbc;

    MaintenancePlanStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    List<PlanItem> list(UUID spaceId) {
        return scoped("SELECT * FROM maintenance_plan_item WHERE " + scope(spaceId) + " ORDER BY next_due, title, plan_item_id", spaceId)
                .query(MaintenancePlanStore::item).list();
    }

    /** Lee el ítem del ámbito y bloquea su fila hasta el fin de la transacción. */
    Optional<PlanItem> lock(UUID spaceId, UUID planItemId) {
        return scoped("SELECT * FROM maintenance_plan_item WHERE plan_item_id = :id AND " + scope(spaceId) + " FOR UPDATE", spaceId)
                .param("id", planItemId).query(MaintenancePlanStore::item).optional();
    }

    void insert(PlanItem i, UUID createdBy) {
        jdbc.sql("""
                INSERT INTO maintenance_plan_item (plan_item_id, space_id, title, description, asset, every_days, next_due, active,
                                                   created_by)
                VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?)
                """).param(i.planItemId()).param(i.spaceId()).param(i.title()).param(i.description()).param(i.asset())
                .param((short) i.everyDays()).param(i.nextDue()).param(i.active()).param(createdBy).update();
    }

    void update(PlanItem i) {
        scoped("UPDATE maintenance_plan_item SET title = :title, description = :description, asset = :asset, every_days = :every, "
                + "next_due = :due, active = :active WHERE plan_item_id = :id AND " + scope(i.spaceId()), i.spaceId())
                .param("title", i.title()).param("description", i.description()).param("asset", i.asset())
                .param("every", (short) i.everyDays()).param("due", i.nextDue()).param("active", i.active()).param("id", i.planItemId())
                .update();
    }

    /**
     * Borra el ítem. Las órdenes ya generadas se conservan: solo pierden el vínculo ({@code plan_item_id}) y mantienen
     * {@code source_task} como origen. Devuelve cuántas se desvincularon.
     */
    int delete(UUID planItemId) {
        int detached = jdbc.sql("UPDATE work_item SET plan_item_id = NULL WHERE plan_item_id = ?").param(planItemId).update();
        jdbc.sql("DELETE FROM maintenance_plan_item WHERE plan_item_id = ?").param(planItemId).update();
        return detached;
    }

    private static String scope(UUID spaceId) {
        return spaceId == null ? "space_id IS NULL" : "space_id = :space";
    }

    private JdbcClient.StatementSpec scoped(String sql, UUID spaceId) {
        JdbcClient.StatementSpec spec = jdbc.sql(sql);
        return spaceId == null ? spec : spec.param("space", spaceId);
    }

    private static PlanItem item(ResultSet rs, int row) throws SQLException {
        return new PlanItem(rs.getObject("plan_item_id", UUID.class), rs.getObject("space_id", UUID.class), rs.getString("title"),
                rs.getString("description"), rs.getString("asset"), rs.getInt("every_days"), rs.getObject("next_due", LocalDate.class),
                rs.getBoolean("active"));
    }
}
