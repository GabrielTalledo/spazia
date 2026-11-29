package pe.edu.pucp.tesis.spazia.operations.internal.board;

import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Component;

/** Lista de verificación de una tarea (FE-19, SPEC-029 R10 y R11); el llamador ya comprobó el espacio y bloqueó la tarea. */
@Component
class ChecklistStore {

    record Check(UUID id, String label, boolean done, UUID doneBy, Instant doneAt, int position) {
    }

    private final JdbcClient jdbc;

    ChecklistStore(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    List<Check> list(UUID workItemId) {
        return jdbc.sql("SELECT * FROM work_item_check WHERE work_item_id = ? ORDER BY position").param(workItemId)
                .query((rs, i) -> new Check(rs.getObject("check_id", UUID.class), rs.getString("label"), rs.getBoolean("done"),
                        rs.getObject("done_by", UUID.class), WorkItemRow.instant(rs, "done_at"), rs.getInt("position")))
                .list();
    }

    Optional<Check> find(UUID workItemId, UUID checkId) {
        return list(workItemId).stream().filter(c -> c.id().equals(checkId)).findFirst();
    }

    int pending(UUID workItemId) {
        return jdbc.sql("SELECT count(*) FROM work_item_check WHERE work_item_id = ? AND NOT done").param(workItemId)
                .query(Integer.class).single();
    }

    /** Añade un punto al final; si las posiciones llegaron al tope por bajas anteriores, las compacta antes. */
    UUID add(UUID workItemId, String label) {
        List<Check> current = list(workItemId);
        if (current.size() >= WorkItemInput.MAX_CHECKS) {
            throw BoardException.unprocessable("checklist_full", "label",
                    "La lista admite hasta " + WorkItemInput.MAX_CHECKS + " puntos.");
        }
        int next = current.isEmpty() ? 0 : current.getLast().position() + 1;
        if (next >= WorkItemInput.MAX_CHECKS) {
            for (int i = 0; i < current.size(); i++) {
                jdbc.sql("UPDATE work_item_check SET position = ? WHERE check_id = ?").params((short) i, current.get(i).id()).update();
            }
            next = current.size();
        }
        UUID id = UUID.randomUUID();
        jdbc.sql("INSERT INTO work_item_check (check_id, work_item_id, label, position) VALUES (?, ?, ?, ?)")
                .params(id, workItemId, label, (short) next).update();
        return id;
    }

    void rename(UUID checkId, String label) {
        jdbc.sql("UPDATE work_item_check SET label = ? WHERE check_id = ?").params(label, checkId).update();
    }

    void mark(UUID checkId, boolean done, UUID by, Instant at) {
        jdbc.sql("UPDATE work_item_check SET done = ?, done_by = ?, done_at = ? WHERE check_id = ?")
                .params(done, done ? by : null, done ? at.atOffset(ZoneOffset.UTC) : null, checkId).update();
    }

    void delete(UUID checkId) {
        jdbc.sql("DELETE FROM work_item_check WHERE check_id = ?").param(checkId).update();
    }
}
