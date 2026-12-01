package pe.edu.pucp.tesis.spazia.alerting.internal;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import tools.jackson.databind.JsonNode;

/** Validación de los cuerpos de reglas de alerta y de destinatarios, con mensajes en español por campo (FE-43, RF-13). */
final class RuleValidator {

    private static final Set<String> SOURCES = Set.of("variable", "node_silence");
    private static final Set<String> OPERATORS = Set.of("above", "below", "outside");
    private static final Set<String> SEVERITIES = Set.of("low", "medium", "high");
    private static final Set<String> LOCAL_ALARMS = Set.of("none", "display", "display_sound");

    private static final int RESPONSE_STEPS_MAX = 600;
    private static final int CONSEQUENCE_MAX = 200;
    /** Marca de un valor que no es texto: es un carácter de control y por eso la validación lo rechaza. */
    private static final String NOT_TEXT = String.valueOf((char) 0);

    private RuleValidator() {
    }

    /** Valida la regla ya combinada (creación o cambio parcial); {@code variableEnabled} indica si la variable existe en el espacio. */
    static List<FieldIssue> rule(AlertRule r, boolean variableEnabled) {
        List<FieldIssue> e = new ArrayList<>();
        if (!SOURCES.contains(r.source())) {
            e.add(new FieldIssue("source", "Usa variable o node_silence."));
        }
        if (!OPERATORS.contains(r.operator())) {
            e.add(new FieldIssue("operator", "Usa above, below u outside."));
        }
        if (!SEVERITIES.contains(r.severity())) {
            e.add(new FieldIssue("severity", "Usa low, medium o high."));
        }
        if (r.holdSeconds() < 0) {
            e.add(new FieldIssue("hold_seconds", "Debe ser un entero no negativo."));
        }
        if (!(r.hysteresis() >= 0)) {
            e.add(new FieldIssue("hysteresis", "Debe ser un número no negativo."));
        }
        if (r.localAlarm() == null || !LOCAL_ALARMS.contains(r.localAlarm())) {
            e.add(new FieldIssue("local_alarm", "Usa none, display o display_sound."));
        }
        if (r.escalationMinutes() < 5 || r.escalationMinutes() > 120) {
            e.add(new FieldIssue("escalation_minutes", "Debe estar entre 5 y 120 minutos."));
        }
        freeTextIssues("response_steps", r.responseSteps(), RESPONSE_STEPS_MAX, e);
        freeTextIssues("consequence", r.consequence(), CONSEQUENCE_MAX, e);
        if ("variable".equals(r.source())) {
            variableIssues(r, variableEnabled, e);
        }
        return e;
    }

    private static void variableIssues(AlertRule r, boolean variableEnabled, List<FieldIssue> e) {
        if (r.variableCode() == null || !variableEnabled) {
            e.add(new FieldIssue("variable", "Indica una variable habilitada en el espacio."));
        }
        boolean needLow = "below".equals(r.operator()) || "outside".equals(r.operator());
        boolean needHigh = "above".equals(r.operator()) || "outside".equals(r.operator());
        if (needLow && (r.thresholdLow() == null || r.thresholdLow().isNaN())) {
            e.add(new FieldIssue("threshold_low", "Indica el umbral inferior."));
        }
        if (needHigh && (r.thresholdHigh() == null || r.thresholdHigh().isNaN())) {
            e.add(new FieldIssue("threshold_high", "Indica el umbral superior."));
        }
        if (r.thresholdLow() != null && r.thresholdHigh() != null && r.thresholdLow() > r.thresholdHigh()) {
            e.add(new FieldIssue("threshold_low", "El umbral inferior no puede superar al superior."));
        }
    }

    private static void freeTextIssues(String field, String v, int max, List<FieldIssue> e) {
        if (v == null) {
            return;
        }
        if (v.chars().anyMatch(c -> c != '\n' && Character.isISOControl(c))) {
            e.add(new FieldIssue(field, "Escribe solo texto."));
        } else if (v.codePointCount(0, v.length()) > max) {
            e.add(new FieldIssue(field, "Usa como máximo " + max + " caracteres."));
        }
    }

    /**
     * Texto libre opcional (CAMBIO-019): sin tabuladores, espacios sobrantes ni líneas vacías; vacío o {@code null} borra el campo y,
     * si la clave no viene, se conserva {@code fallback}.
     */
    static String freeText(JsonNode b, String key, String fallback) {
        JsonNode n = b.path(key);
        if (n.isMissingNode()) {
            return fallback;
        }
        if (n.isNull()) {
            return null;
        }
        if (!n.isString()) {
            return NOT_TEXT;
        }
        String clean = n.asString().replace('\t', ' ').lines().map(String::strip).filter(l -> !l.isEmpty())
                .collect(Collectors.joining("\n"));
        return clean.isEmpty() ? null : clean;
    }

    static List<FieldIssue> recipient(RuleStore.RecipientRule r) {
        List<FieldIssue> e = new ArrayList<>();
        if (!Set.of("initial", "escalation").contains(String.valueOf(r.stage()))) {
            e.add(new FieldIssue("stage", "Usa initial o escalation."));
        }
        if (!SEVERITIES.contains(String.valueOf(r.minSeverity()))) {
            e.add(new FieldIssue("min_severity", "Usa low, medium o high."));
        }
        if (!Set.of("operator", "admin").contains(String.valueOf(r.targetRole()))) {
            e.add(new FieldIssue("target_role", "Usa operator o admin."));
        }
        if (!Set.of("platform", "email").contains(String.valueOf(r.channel()))) {
            e.add(new FieldIssue("channel", "Usa platform o email."));
        }
        if (r.targetUserId() != null
                && !r.targetUserId().matches("^[0-9a-fA-F]{8}-([0-9a-fA-F]{4}-){3}[0-9a-fA-F]{12}$")) {
            e.add(new FieldIssue("target_user_id", "Elige una persona válida."));
        }
        clock("quiet_start", r.quietStart(), e);
        clock("quiet_end", r.quietEnd(), e);
        return e;
    }

    private static void clock(String field, String v, List<FieldIssue> e) {
        if (v == null || !v.matches("^([01][0-9]|2[0-3]):[0-5][0-9]$")) {
            e.add(new FieldIssue(field, "Usa el formato HH:MM."));
        }
    }

    static String text(JsonNode b, String key, String fallback) {
        JsonNode n = b.path(key);
        if (n.isMissingNode()) {
            return fallback;
        }
        return n.isString() ? n.asString() : n.isNull() ? null : "?";
    }

    static Double number(JsonNode b, String key, Double fallback) {
        JsonNode n = b.path(key);
        if (n.isMissingNode()) {
            return fallback;
        }
        return n.isNull() ? null : n.isNumber() ? Double.valueOf(n.asDouble()) : Double.valueOf(Double.NaN);
    }

    static int integer(JsonNode b, String key, int fallback) {
        JsonNode n = b.path(key);
        return n.isMissingNode() ? fallback : n.isInt() ? n.asInt() : Integer.MIN_VALUE;
    }

    static boolean bool(JsonNode b, String key, boolean fallback) {
        JsonNode n = b.path(key);
        return n.isMissingNode() || !n.isBoolean() ? fallback : n.asBoolean();
    }
}
