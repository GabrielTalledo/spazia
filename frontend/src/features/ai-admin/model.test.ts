// Pruebas del modelo del panel de IA (FE-116): rango en hora de Lima, validación de topes y traducción de motivos.
import { describe, expect, it } from "vitest";
import { draftOf, groupLabel, rangeOf, reasonText, roleText, toSettings } from "./model";

const base = {
  enabled: true,
  daily_questions: { user: 5, operator: 20, admin: 50 },
  monthly_budget_usd: 30,
  max_cost_per_question_usd: 0.05,
};

describe("rangeOf", () => {
  it("cuenta el día de hoy y usa la fecha de Lima", () => {
    const r = rangeOf(7, new Date("2026-11-28T03:00:00Z")); // 22:00 del 27 en Lima
    expect(r.to).toBe("2026-11-27");
    expect(r.from).toBe("2026-11-21");
  });
});

describe("toSettings", () => {
  const draft = draftOf(base);
  it("devuelve el cuerpo completo con los valores editados", () => {
    const out = toSettings(base, { ...draft, user: "8", monthly: "45,5" });
    expect(out?.daily_questions.user).toBe(8);
    expect(out?.monthly_budget_usd).toBe(45.5);
    expect(out?.enabled).toBe(true);
  });
  it("rechaza el tope de usuario fuera de 3 a 10 y los números inválidos", () => {
    expect(toSettings(base, { ...draft, user: "2" })).toBeNull();
    expect(toSettings(base, { ...draft, user: "11" })).toBeNull();
    expect(toSettings(base, { ...draft, monthly: "abc" })).toBeNull();
    expect(toSettings(base, { ...draft, alert: "150" })).toBeNull();
  });
  it("omite el tope por espacio vacío", () => {
    expect(toSettings(base, draft)).not.toHaveProperty("space_monthly_cap_usd");
  });
});

describe("textos", () => {
  it("traduce el motivo y nunca muestra el código", () => {
    expect(reasonText({ reason_code: "prompt_injection" })).toBe("Intento de cambiar las instrucciones");
    expect(reasonText({ reason_code: "zzz_unknown" })).toBe("Otro motivo");
  });
  it("da texto propio a cada motivo que registra el servidor", () => {
    expect(reasonText({ reason_code: "injection_pattern", layer: "prefilter" })).toBe(
      "Intento de cambiar las instrucciones",
    );
    expect(reasonText({ reason_code: "unsafe", layer: "intent" })).toBe("Pedido no seguro");
    expect(reasonText({ reason_code: "personal_data_or_markup", layer: "output" })).toBe("Datos sensibles");
    expect(reasonText({ reason_code: "unverified_figure", layer: "output" })).toBe(
      "Cifra que no coincide con los datos",
    );
    expect(reasonText({ reason_code: "unauthorized", layer: "authorization" })).toBe("Sin permiso sobre el espacio");
  });
  it("distingue «fuera de alcance» según la capa", () => {
    expect(reasonText({ reason_code: "out_of_scope", layer: "intent" })).toBe("Fuera de lo que puede responder");
    expect(reasonText({ reason_code: "out_of_scope", layer: "authorization" })).toBe("Sin permiso sobre el espacio");
  });
  it("rotula el rol ausente como automático", () => {
    expect(roleText(null)).toBe("Automático");
  });
  it("escribe el día corto y deja el resto como viene", () => {
    expect(groupLabel("day", "2026-11-05", "2026-11-05")).toMatch(/05/);
    expect(groupLabel("space", "x", "Cancha 1")).toBe("Cancha 1");
  });
});
