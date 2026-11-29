package pe.edu.pucp.tesis.spazia.space.internal.templates;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import pe.edu.pucp.tesis.spazia.shared.web.FieldIssue;
import pe.edu.pucp.tesis.spazia.space.internal.SpaceRules;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.node.JsonNodeFactory;
import tools.jackson.databind.node.ObjectNode;

/**
 * Validación de {@code SpaceTemplateProfile} (SPEC-030 R7, FE-81): un perfil inválido es 422 y no se guarda. Tipo, zona y horario usan
 * las reglas del espacio; la política replica los límites de la política vigente de reservas (booking no es dependencia de space).
 */
final class TemplateProfileRules {

    private static final Set<String> FIELDS = Set.of("space_kind", "capacity", "timezone", "opening_hours", "reservable", "variables",
            "alert_rules", "booking_policy");
    private static final Set<String> RULE_FIELDS = Set.of("variable", "operator", "threshold", "duration_minutes", "severity");
    private static final Set<String> POLICY_INTS = Set.of("slot_minutes", "min_minutes", "max_minutes", "max_advance_days",
            "max_active_per_user", "cancel_deadline_minutes", "no_show_release_minutes");
    private static final Set<String> POLICY_FIELDS = Set.of("slot_minutes", "min_minutes", "max_minutes", "max_advance_days",
            "max_active_per_user", "cancel_deadline_minutes", "no_show_release_minutes", "waitlist_enabled", "max_per_day_per_user",
            "check_in_required", "waitlist_offer_minutes");

    private TemplateProfileRules() {
    }

    /** Errores del perfil, con el campo como {@code profile.<ruta>}; vacío si es válido. */
    static List<FieldIssue> validate(JsonNode p, Set<String> catalog) {
        List<FieldIssue> out = new ArrayList<>();
        if (p == null || !p.isObject()) {
            out.add(issue("", "El perfil debe ser un objeto."));
            return out;
        }
        for (String name : p.propertyNames()) {
            if (!FIELDS.contains(name)) {
                out.add(issue(name, "Este campo no se admite en el perfil."));
            }
        }
        for (String name : FIELDS) {
            if (!p.has(name)) {
                out.add(issue(name, "Falta este dato del perfil."));
            }
        }
        if (!out.isEmpty()) {
            return out;
        }
        space(p, out);
        if (!p.get("reservable").isBoolean()) {
            out.add(issue("reservable", "Indica si el espacio admite reservas."));
        }
        Set<String> variables = variables(p.get("variables"), catalog, out);
        rules(p.get("alert_rules"), variables, out);
        policy(p.get("booking_policy"), out);
        return out;
    }

    /** Tipo, aforo, zona y horario con las mismas reglas que el alta del espacio; el aforo del perfil llega a 5000. */
    private static void space(JsonNode p, List<FieldIssue> out) {
        ObjectNode probe = JsonNodeFactory.instance.objectNode();
        probe.put("name", "perfil");
        probe.set("kind", p.get("space_kind"));
        probe.set("capacity", p.get("capacity"));
        probe.set("timezone", p.get("timezone"));
        probe.set("opening_hours", p.get("opening_hours"));
        for (FieldIssue i : SpaceRules.validate(probe, true)) {
            String field = "kind".equals(i.field()) ? "space_kind" : i.field();
            out.add(issue(field, i.message()));
        }
        JsonNode cap = p.get("capacity");
        if (cap.isInt() && cap.asInt() > 5000) {
            out.add(issue("capacity", "El aforo de referencia va de 1 a 5000."));
        }
    }

    private static Set<String> variables(JsonNode v, Set<String> catalog, List<FieldIssue> out) {
        Set<String> codes = new HashSet<>();
        if (!v.isArray() || v.size() < 1 || v.size() > 12) {
            out.add(issue("variables", "Elige entre 1 y 12 variables."));
            return codes;
        }
        for (JsonNode c : v) {
            if (!c.isString() || !catalog.contains(c.asString())) {
                out.add(issue("variables", "Hay una variable que no existe en el catálogo."));
            } else if (!codes.add(c.asString())) {
                out.add(issue("variables", "Hay una variable repetida."));
            }
        }
        return codes;
    }

    private static void rules(JsonNode rules, Set<String> variables, List<FieldIssue> out) {
        if (!rules.isArray() || rules.size() > 24) {
            out.add(issue("alert_rules", "Indica hasta 24 reglas de alerta."));
            return;
        }
        for (int i = 0; i < rules.size(); i++) {
            JsonNode r = rules.get(i);
            String at = "alert_rules[" + i + "]";
            if (!r.isObject() || !r.propertyNames().stream().allMatch(RULE_FIELDS::contains)
                    || !RULE_FIELDS.stream().allMatch(r::has)) {
                out.add(issue(at, "Cada regla lleva variable, operador, umbral, duración y severidad."));
                continue;
            }
            if (!variables.contains(r.get("variable").asString(""))) {
                out.add(issue(at + ".variable", "La regla usa una variable que el perfil no activa."));
            }
            if (!Set.of("gt", "lt").contains(r.get("operator").asString(""))) {
                out.add(issue(at + ".operator", "Usa mayor que (gt) o menor que (lt)."));
            }
            if (!r.get("threshold").isNumber()) {
                out.add(issue(at + ".threshold", "El umbral debe ser un número."));
            }
            JsonNode d = r.get("duration_minutes");
            if (!d.isInt() || d.asInt() < 1 || d.asInt() > 240) {
                out.add(issue(at + ".duration_minutes", "La duración va de 1 a 240 minutos."));
            }
            if (!Set.of("low", "medium", "high").contains(r.get("severity").asString(""))) {
                out.add(issue(at + ".severity", "Usa baja, media o alta."));
            }
        }
    }

    /** Mismos límites que la política de reservas vigente (FE-08). */
    private static void policy(JsonNode b, List<FieldIssue> out) {
        if (!b.isObject() || !b.propertyNames().stream().allMatch(POLICY_FIELDS::contains)
                || !POLICY_INTS.stream().allMatch(f -> b.path(f).isInt()) || !b.path("waitlist_enabled").isBoolean()) {
            out.add(issue("booking_policy", "La política de reservas está incompleta o tiene valores no válidos."));
            return;
        }
        int slot = b.get("slot_minutes").asInt();
        int min = b.get("min_minutes").asInt();
        int max = b.get("max_minutes").asInt();
        int perDay = b.has("max_per_day_per_user") ? b.get("max_per_day_per_user").asInt(0) : 1;
        int offer = b.has("waitlist_offer_minutes") ? b.get("waitlist_offer_minutes").asInt(0) : 30;
        boolean ok = slot >= 1 && slot <= 1440 && min >= 1 && max >= min && min % slot == 0 && max % slot == 0
                && b.get("max_advance_days").asInt() >= 0 && b.get("max_advance_days").asInt() <= 366
                && b.get("max_active_per_user").asInt() >= 1 && b.get("max_active_per_user").asInt() <= 1000
                && perDay >= 1 && perDay <= 1000 && offer >= 5 && offer <= 1440
                && b.get("cancel_deadline_minutes").asInt() >= 0 && b.get("no_show_release_minutes").asInt() >= 0
                && Math.max(max, Math.max(b.get("cancel_deadline_minutes").asInt(), b.get("no_show_release_minutes").asInt()))
                <= Short.MAX_VALUE
                && (!b.has("check_in_required") || b.get("check_in_required").isBoolean());
        if (!ok) {
            out.add(issue("booking_policy", "Revisa la política: franja de 1 a 1440 minutos, duraciones múltiplos de la franja y "
                    + "máxima no menor que la mínima, anticipación de 0 a 366 días y al menos una reserva por persona."));
        }
    }

    private static FieldIssue issue(String field, String message) {
        return new FieldIssue(field.isEmpty() ? "profile" : "profile." + field, message);
    }
}
