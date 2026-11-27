package pe.edu.pucp.tesis.spazia.shared.metrics.backup;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import pe.edu.pucp.tesis.spazia.shared.metrics.backup.BackupDrillStore.Drill;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import tools.jackson.databind.json.JsonMapper;

/** CP-30, RNF-08: un ensayo solo se aprueba con RTO ≤ 30 min y RPO ≤ 5 min medidos; la forma inválida no llega a la base. */
class BackupDrillRulesTest {

    private static final JsonMapper JSON = JsonMapper.builder().build();
    private static final String BASE = "\"source_kind\":\"pitr\",\"started_at\":\"2026-11-26T10:00:00Z\",\"target_label\":\"restaurada\"";

    private static Drill merge(String body, Drill current, List<FieldIssue> issues) {
        return BackupDrillRules.merge(UUID.randomUUID(), JSON.readTree(body), current, issues);
    }

    private static List<String> fields(List<FieldIssue> issues) {
        return issues.stream().map(FieldIssue::field).toList();
    }

    @Test
    @DisplayName("Un ensayo nuevo sin resultado queda en curso y sin fin")
    void newDrillDefaultsToRunning() {
        List<FieldIssue> issues = new ArrayList<>();
        Drill d = merge("{" + BASE + "}", null, issues);

        assertThat(issues).isEmpty();
        assertThat(d.outcome()).isEqualTo("running");
        assertThat(BackupDrillRules.shape(d)).isEmpty();
        assertThat(BackupDrillRules.business(d)).isEmpty();
    }

    @Test
    @DisplayName("400: campos ajenos, tipos y enumeraciones inválidas se informan por campo")
    void shapeErrorsAreReported() {
        List<FieldIssue> issues = new ArrayList<>();
        merge("{\"source_kind\":\"tape\",\"rto_seconds\":-1,\"extra\":1,\"started_at\":\"ayer\",\"target_label\":\"x\"}", null, issues);
        assertThat(fields(issues)).contains("extra", "rto_seconds", "started_at");

        Drill d = merge("{\"source_kind\":\"tape\",\"started_at\":\"2026-11-26T10:00:00Z\",\"target_label\":\"x\",\"evidence_ref\":\"EV-1\"}",
                null, new ArrayList<>());
        assertThat(fields(BackupDrillRules.shape(d))).contains("source_kind", "evidence_ref");
    }

    @Test
    @DisplayName("422: aprobar sin cifras o fuera de meta se rechaza; dentro de meta se acepta")
    void passedNeedsMeasuredTargets() {
        String closed = "{" + BASE + ",\"finished_at\":\"2026-11-26T10:20:00Z\",\"outcome\":\"passed\"";
        Drill noMeasures = merge(closed + "}", null, new ArrayList<>());
        assertThat(fields(BackupDrillRules.business(noMeasures))).containsExactly("rto_seconds", "rpo_seconds");

        Drill tooSlow = merge(closed + ",\"rto_seconds\":1801,\"rpo_seconds\":301}", null, new ArrayList<>());
        assertThat(fields(BackupDrillRules.business(tooSlow))).containsExactly("rto_seconds", "rpo_seconds");

        Drill onTarget = merge(closed + ",\"rto_seconds\":1800,\"rpo_seconds\":300}", null, new ArrayList<>());
        assertThat(BackupDrillRules.business(onTarget)).isEmpty();
    }

    @Test
    @DisplayName("422: un ensayo cerrado necesita fin y uno en curso no lo lleva")
    void finishMatchesOutcome() {
        Drill failedOpen = merge("{" + BASE + ",\"outcome\":\"failed\"}", null, new ArrayList<>());
        assertThat(fields(BackupDrillRules.business(failedOpen))).containsExactly("finished_at");

        Drill runningClosed = merge("{" + BASE + ",\"finished_at\":\"2026-11-26T10:20:00Z\"}", null, new ArrayList<>());
        assertThat(fields(BackupDrillRules.business(runningClosed))).containsExactly("finished_at");
    }

    @Test
    @DisplayName("PATCH conserva lo no enviado del ensayo vigente")
    void patchMergesOverCurrent() {
        Drill current = merge("{" + BASE + "}", null, new ArrayList<>());
        Drill closed = merge("{\"outcome\":\"failed\",\"finished_at\":\"2026-11-26T10:40:00Z\",\"notes\":\"sin red\"}", current,
                new ArrayList<>());

        assertThat(closed.sourceKind()).isEqualTo("pitr");
        assertThat(closed.targetLabel()).isEqualTo("restaurada");
        assertThat(closed.notes()).isEqualTo("sin red");
        assertThat(BackupDrillRules.business(closed)).isEmpty();
    }
}
