// Pruebas de las reglas de plantillas (FE-81, SPEC-030 R5-R7): borrador, validación y cuerpo del contrato.
import { describe, expect, it } from "vitest";
import { ProblemError } from "../../api/http";
import type { SpaceTemplate } from "./TemplateApi";
import { draftOf, newRule, saveError, validate } from "./TemplateModel";

const park: SpaceTemplate = {
  template_id: "t1",
  name: "Parque",
  template_kind: "park",
  status: "active",
  profile: {
    space_kind: "park",
    capacity: 200,
    timezone: "America/Lima",
    opening_hours: { mon: [["06:00", "22:00"]] } as unknown as SpaceTemplate["profile"]["opening_hours"],
    reservable: false,
    variables: ["temperature", "uv_index"],
    alert_rules: [{ variable: "uv_index", operator: "gt", threshold: 8, duration_minutes: 30, severity: "medium" }],
    booking_policy: {
      slot_minutes: 60,
      min_minutes: 60,
      max_minutes: 120,
      max_advance_days: 14,
      max_active_per_user: 1,
      cancel_deadline_minutes: 120,
      no_show_release_minutes: 15,
      waitlist_enabled: false,
    },
  },
};

describe("plantillas de espacio", () => {
  it("un borrador sin cambios vuelve al mismo perfil", () => {
    const { errors, body } = validate(draftOf(park));
    expect(errors).toEqual({});
    expect(body?.profile.alert_rules).toEqual(park.profile.alert_rules);
    expect(body?.profile.variables).toEqual(["temperature", "uv_index"]);
    expect(body?.profile.capacity).toBe(200);
  });

  it("duplicar usa el nombre nuevo y conserva el perfil", () => {
    const d = draftOf(park, "Copia de Parque");
    expect(d.name).toBe("Copia de Parque");
    expect(d.rules).toHaveLength(1);
  });

  it("marca aforo, horario y reglas fuera de los límites", () => {
    const d = { ...draftOf(park), capacity: "6000", hours: { ...draftOf(park).hours, tue: "22:00–06:00" } };
    d.rules = [{ ...newRule("humidity_x"), threshold: "abc", duration: "500" }];
    const { errors, body } = validate(d);
    expect(body).toBeUndefined();
    expect(Object.keys(errors).sort()).toEqual(
      ["capacity", "h-tue", "rule-0-duration", "rule-0-threshold", "rule-0-variable"].sort(),
    );
  });

  it("exige al menos una variable y límites de la política", () => {
    const d = draftOf(park);
    d.variables = [];
    d.policy.waitlist_offer_minutes = "2";
    const { errors } = validate(d);
    expect(errors.variables?.key).toBe("templates.err.variables");
    expect(errors.waitlist_offer_minutes?.params).toEqual({ min: 5, max: 1440 });
  });

  it("traduce los rechazos del servidor sin mostrar códigos", () => {
    expect(saveError(new ProblemError(409, { code: "template_name_taken" }))).toBe("templates.err.taken");
    expect(saveError(new ProblemError(409, { code: "template_archived" }))).toBe("templates.err.archived");
    expect(saveError(new ProblemError(422, {}))).toBe("templates.err.invalid");
    expect(saveError(new ProblemError(500, {}), "status")).toBe("templates.err.action");
  });
});
