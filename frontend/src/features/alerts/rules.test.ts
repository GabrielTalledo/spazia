// Pruebas del editor de reglas (FE-43, FE-100, RF-12): validación como el contrato, cuerpo de la petición, plantillas,
// errores del núcleo por campo y condición en palabras.
import { describe, expect, it } from "vitest";
import type { AlertRule } from "./api";
import {
  draftFromRule,
  newDraft,
  parseNumber,
  ruleCause,
  saveProblem,
  serverErrors,
  templatesFor,
  toBody,
  validateDraft,
} from "./rules";

const VARS = ["uv_index", "temp_c"];
const TEMP = { name: "Temperatura", unit: "°C", digits: 1 };

const regla: AlertRule = {
  alert_rule_id: "00000000-0000-4000-8000-0000000000r1",
  source: "variable",
  variable: "temp_c",
  operator: "outside",
  threshold_low: 5,
  threshold_high: 30,
  hold_seconds: 90,
  hysteresis: 0.5,
  severity: "medium",
  escalation_minutes: 45,
  enabled: true,
  local_alarm: "display_sound",
  response_steps: "Revisar la sombra\nAvisar al encargado",
  consequence: "Riesgo de golpe de calor",
};

describe("parseNumber", () => {
  it("acepta coma o punto y distingue vacío de inválido", () => {
    expect(parseNumber("7,5")).toBe(7.5);
    expect(parseNumber(" -2 ")).toBe(-2);
    expect(parseNumber("")).toBeNull();
    expect(parseNumber("abc")).toBeNaN();
  });
});

describe("borrador y cuerpo", () => {
  it("una regla existente vuelve igual tras pasar por el formulario, sin su identificador", () => {
    const { alert_rule_id: _id, ...resto } = regla;
    expect(toBody(draftFromRule(regla))).toEqual(resto);
    expect(draftFromRule(regla).holdMinutes).toBe("1.5");
  });

  it("un procedimiento en blanco se envía como nulo para borrarlo", () => {
    const d = { ...draftFromRule(regla), responseSteps: "  \n ", consequence: "" };
    expect(toBody(d)).toMatchObject({ response_steps: null, consequence: null });
  });

  it("anula el umbral que el operador no usa", () => {
    const d = { ...draftFromRule(regla), operator: "above" as const };
    expect(toBody(d)).toMatchObject({ threshold_low: null, threshold_high: 30 });
  });

  it("la regla del nodo no envía medición ni límites", () => {
    const body = toBody(newDraft("nodeSilence", VARS));
    expect(body).toMatchObject({ source: "node_silence", variable: null, threshold_low: null, threshold_high: null });
  });

  it("la regla sin aviso en el lugar declarado equivale a ninguno", () => {
    const vieja = { ...regla, local_alarm: undefined } as unknown as AlertRule;
    expect(draftFromRule(vieja).localAlarm).toBe("none");
  });
});

describe("validateDraft", () => {
  it("una plantilla completa no tiene errores", () => {
    expect(validateDraft(newDraft("uvHigh", VARS), VARS)).toEqual({});
  });

  it("pide los límites según la condición y su orden", () => {
    const d = { ...newDraft("blank", VARS), operator: "outside" as const };
    const e = validateDraft(d, VARS);
    expect(e.low?.key).toBe("alerts.rules.err.lowRequired");
    expect(e.high?.key).toBe("alerts.rules.err.highRequired");
    expect(validateDraft({ ...d, low: "40", high: "10" }, VARS).low?.key).toBe("alerts.rules.err.order");
    expect(validateDraft({ ...d, low: "x", high: "10" }, VARS).low?.key).toBe("alerts.rules.err.number");
    expect(validateDraft({ ...d, operator: "above" }, VARS).high?.key).toBe("alerts.rules.err.limitRequired");
  });

  it("exige una medición del espacio, margen no negativo, permanencia y escalamiento en rango", () => {
    const d = { ...newDraft("uvHigh", VARS), variable: "rh", hysteresis: "-1", holdMinutes: "", escalation: "4" };
    const e = validateDraft(d, VARS);
    expect(Object.keys(e).sort()).toEqual(["escalation", "holdMinutes", "hysteresis", "variable"]);
    expect(validateDraft({ ...newDraft("uvHigh", VARS), escalation: "120" }, VARS)).toEqual({});
    expect(validateDraft({ ...newDraft("uvHigh", VARS), escalation: "7.5" }, VARS).escalation).toBeDefined();
  });

  it("la regla del nodo no pide medición ni límites", () => {
    expect(validateDraft(newDraft("nodeSilence", []), [])).toEqual({});
  });
});

describe("plantillas", () => {
  it("ofrece solo las que el espacio puede medir", () => {
    expect(templatesFor(["temp_c"])).toEqual(["blank", "heat", "nodeSilence"]);
    expect(templatesFor(VARS)).toContain("uvHigh");
  });
});

describe("rechazos del núcleo", () => {
  it("traduce los campos conocidos y omite los ajenos", () => {
    const e = serverErrors([{ field: "threshold_high" }, { field: "local_alarm" }, { field: "otro" }]);
    expect(Object.keys(e).sort()).toEqual(["high", "localAlarm"]);
    expect(serverErrors(undefined)).toEqual({});
  });

  it("elige el mensaje general por estado", () => {
    expect(saveProblem(422)).toBe("alerts.rules.problem.invalid");
    expect(saveProblem(400)).toBe("alerts.rules.problem.invalid");
    expect(saveProblem(403)).toBe("alerts.rules.problem.forbidden");
    expect(saveProblem(409)).toBe("alerts.rules.problem.conflict");
    expect(saveProblem(500)).toBe("alerts.rules.problem.generic");
  });
});

describe("ruleCause", () => {
  it("escribe la condición con unidad y notación local", () => {
    const c = ruleCause(toBody(draftFromRule(regla)), TEMP, "title");
    expect(c).toEqual({ key: "alerts.cause.outside", params: { variable: "Temperatura", low: "5 °C", high: "30 °C" } });
  });

  it("la vista previa queda incompleta sin límite", () => {
    const d = { ...newDraft("blank", VARS), variable: "temp_c" };
    expect(ruleCause(toBody(d), TEMP, "preview")).toBeNull();
    expect(ruleCause(toBody(newDraft("nodeSilence", VARS)), undefined, "title")?.key).toBe("alerts.cause.nodeSilence");
  });
});
