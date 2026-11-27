package pe.edu.pucp.tesis.spazia.shared.metrics.backup;

import java.time.Instant;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import pe.edu.pucp.tesis.spazia.shared.metrics.backup.BackupDrillStore.Drill;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import tools.jackson.databind.JsonNode;

/**
 * Reglas de {@code BackupDrillWrite} (CP-30, RNF-08). Forma inválida → 400 con sus campos; regla de negocio rota → 422: un ensayo
 * cerrado lleva fin, uno en curso no, y «passed» exige RTO ≤ 30 min y RPO ≤ 5 min medidos.
 */
final class BackupDrillRules {

    static final int RTO_MAX_SECONDS = 1800;
    static final int RPO_MAX_SECONDS = 300;
    static final Set<String> FIELDS = Set.of("source_kind", "restore_point", "started_at", "finished_at", "rto_seconds", "rpo_seconds",
            "outcome", "target_label", "evidence_ref", "notes");
    private static final Set<String> SOURCES = Set.of("pitr", "logical_dump", "snapshot");
    private static final Set<String> OUTCOMES = Set.of("running", "passed", "failed");

    private BackupDrillRules() {
    }

    /** Mezcla el cuerpo sobre el ensayo vigente ({@code null} al crear); los errores de forma se acumulan en {@code issues}. */
    static Drill merge(UUID id, JsonNode b, Drill c, List<FieldIssue> issues) {
        if (b == null || !b.isObject()) {
            issues.add(new FieldIssue("body", "El cuerpo debe ser un objeto JSON."));
            return null;
        }
        for (String name : b.propertyNames()) {
            if (!FIELDS.contains(name)) {
                issues.add(new FieldIssue(name, "Campo no admitido."));
            }
        }
        return new Drill(id, text(b, "source_kind", c == null ? null : c.sourceKind(), issues),
                time(b, "restore_point", c == null ? null : c.restorePoint(), issues),
                time(b, "started_at", c == null ? null : c.startedAt(), issues),
                time(b, "finished_at", c == null ? null : c.finishedAt(), issues),
                seconds(b, "rto_seconds", c == null ? null : c.rtoSeconds(), issues),
                seconds(b, "rpo_seconds", c == null ? null : c.rpoSeconds(), issues),
                text(b, "outcome", c == null ? "running" : c.outcome(), issues),
                text(b, "target_label", c == null ? null : c.targetLabel(), issues),
                text(b, "evidence_ref", c == null ? null : c.evidenceRef(), issues),
                text(b, "notes", c == null ? null : c.notes(), issues));
    }

    /** Forma del ensayo ya mezclado (400). */
    static List<FieldIssue> shape(Drill d) {
        List<FieldIssue> issues = new ArrayList<>();
        if (d.sourceKind() == null || !SOURCES.contains(d.sourceKind())) {
            issues.add(new FieldIssue("source_kind", "Indica el origen: pitr, logical_dump o snapshot."));
        }
        if (d.startedAt() == null) {
            issues.add(new FieldIssue("started_at", "Indica cuándo empezó el ensayo."));
        }
        if (d.outcome() == null || !OUTCOMES.contains(d.outcome())) {
            issues.add(new FieldIssue("outcome", "El resultado debe ser running, passed o failed."));
        }
        if (d.targetLabel() == null || d.targetLabel().isBlank() || d.targetLabel().length() > 120) {
            issues.add(new FieldIssue("target_label", "Nombra la instancia de destino con 1 a 120 caracteres."));
        }
        if (d.evidenceRef() != null && !d.evidenceRef().matches("^EV-[0-9]{3}$")) {
            issues.add(new FieldIssue("evidence_ref", "La evidencia se cita como EV-###."));
        }
        if (d.notes() != null && d.notes().length() > 2000) {
            issues.add(new FieldIssue("notes", "Las notas admiten hasta 2000 caracteres."));
        }
        if (d.startedAt() != null && d.finishedAt() != null && d.finishedAt().isBefore(d.startedAt())) {
            issues.add(new FieldIssue("finished_at", "El fin no puede ser anterior al inicio."));
        }
        return issues;
    }

    /** Reglas de negocio (422) sobre un ensayo con forma válida. */
    static List<FieldIssue> business(Drill d) {
        List<FieldIssue> issues = new ArrayList<>();
        boolean running = "running".equals(d.outcome());
        if (running && d.finishedAt() != null) {
            issues.add(new FieldIssue("finished_at", "Un ensayo en curso aún no tiene fin."));
        }
        if (!running && d.finishedAt() == null) {
            issues.add(new FieldIssue("finished_at", "Un ensayo cerrado necesita su hora de fin."));
        }
        if ("passed".equals(d.outcome())) {
            if (d.rtoSeconds() == null || d.rtoSeconds() > RTO_MAX_SECONDS) {
                issues.add(new FieldIssue("rto_seconds", "Para aprobar, el tiempo de recuperación medido debe ser de 30 min o menos."));
            }
            if (d.rpoSeconds() == null || d.rpoSeconds() > RPO_MAX_SECONDS) {
                issues.add(new FieldIssue("rpo_seconds", "Para aprobar, la pérdida de datos medida debe ser de 5 min o menos."));
            }
        }
        return issues;
    }

    private static String text(JsonNode b, String key, String fallback, List<FieldIssue> issues) {
        if (!b.has(key)) {
            return fallback;
        }
        JsonNode n = b.get(key);
        if (!n.isString()) {
            issues.add(new FieldIssue(key, "Debe ser un texto."));
            return fallback;
        }
        return n.asString();
    }

    private static Instant time(JsonNode b, String key, Instant fallback, List<FieldIssue> issues) {
        String raw = text(b, key, null, issues);
        if (!b.has(key) || raw == null) {
            return b.has(key) ? null : fallback;
        }
        try {
            return Instant.parse(raw);
        } catch (DateTimeParseException e) {
            issues.add(new FieldIssue(key, "Fecha y hora en formato ISO 8601 con zona."));
            return fallback;
        }
    }

    private static Integer seconds(JsonNode b, String key, Integer fallback, List<FieldIssue> issues) {
        if (!b.has(key)) {
            return fallback;
        }
        JsonNode n = b.get(key);
        if (!n.isIntegralNumber() || !n.canConvertToInt() || n.asInt() < 0) {
            issues.add(new FieldIssue(key, "Debe ser un número entero de segundos, 0 o mayor."));
            return fallback;
        }
        return n.asInt();
    }
}
