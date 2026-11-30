import { describe, expect, it } from "vitest";
import type { Alert, AlertRule } from "./api";
import { alertsMessages } from "./messages";
import {
  actionsFor,
  asAlert,
  causeOf,
  durationMessage,
  formatValue,
  isSilenced,
  LOCAL_ALARM,
  localAlarmOf,
  matchesState,
  mostSevere,
  PROBLEM_KEY,
  problemMessage,
  SEVERITY,
  sortAlerts,
  STATE,
  STATE_FILTER_KEY,
  summarize,
  upsertAlert,
  withFocused,
} from "./model";

const alerta = (p: Partial<Alert> = {}): Alert => ({
  alert_id: "a1",
  space_id: "s1",
  alert_rule_id: "r1",
  state: "open",
  severity: "medium",
  opened_at: "2026-11-26T10:00:00Z",
  trigger_value: 31.46,
  variable: "temperature",
  ...p,
});

const regla = (p: Partial<AlertRule> = {}): AlertRule =>
  ({
    alert_rule_id: "r1",
    source: "variable",
    variable: "temperature",
    operator: "above",
    threshold_low: null,
    threshold_high: 30,
    hold_seconds: 300,
    severity: "medium",
    enabled: true,
    ...p,
  }) as AlertRule;

const temperatura = () => ({ name: "Temperatura", unit: "°C", digits: 1 });

describe("catálogo de alertas", () => {
  it("toda clave usada por los mapas existe en el catálogo", () => {
    const claves = [
      ...Object.values(SEVERITY).map((s) => s.key),
      ...Object.values(STATE).map((s) => s.key),
      ...Object.values(STATE_FILTER_KEY),
      ...Object.values(PROBLEM_KEY),
      ...Object.values(LOCAL_ALARM),
    ];
    for (const k of claves) expect(alertsMessages).toHaveProperty([k]);
  });
});

describe("orden y resumen", () => {
  const lista = [
    alerta({ alert_id: "baja", severity: "low", opened_at: "2026-11-26T11:00:00Z" }),
    alerta({ alert_id: "cerrada", severity: "high", state: "closed" }),
    alerta({ alert_id: "alta", severity: "high", state: "acknowledged" }),
    alerta({ alert_id: "media", severity: "medium" }),
  ];
  it("pone primero las activas y, entre ellas, la más severa", () => {
    expect(sortAlerts(lista).map((a) => a.alert_id)).toEqual(["alta", "media", "baja", "cerrada"]);
    expect(mostSevere(lista)?.alert_id).toBe("alta");
    expect(mostSevere([alerta({ state: "closed" })])).toBeNull();
  });
  it("cuenta activas, sin reconocer y de severidad alta", () => {
    expect(summarize(lista)).toEqual({ active: 3, open: 2, high: 1 });
  });
});

describe("acciones permitidas", () => {
  it("solo se reconoce una alerta abierta", () => {
    expect(actionsFor(alerta()).ack).toBe(true);
    expect(actionsFor(alerta({ state: "acknowledged" })).ack).toBe(false);
  });
  it("la severidad alta nunca se silencia", () => {
    const a = actionsFor(alerta({ severity: "high" }));
    expect(a.silence).toBe(false);
    expect(a.silenceBlockedByHigh).toBe(true);
  });
  it("una alerta cerrada no admite acciones", () => {
    expect(actionsFor(alerta({ state: "closed" }))).toEqual({
      ack: false,
      silence: false,
      silenceBlockedByHigh: false,
      close: false,
    });
  });
  it("el silencio vence con el tiempo", () => {
    const a = alerta({ silenced_until: "2026-11-26T12:00:00Z" });
    expect(isSilenced(a, Date.parse("2026-11-26T11:59:00Z"))).toBe(true);
    expect(isSilenced(a, Date.parse("2026-11-26T12:01:00Z"))).toBe(false);
  });
});

describe("causa legible", () => {
  it("usa la condición de la regla con su umbral y unidad", () => {
    expect(causeOf(alerta(), regla(), temperatura)).toEqual({
      key: "alerts.cause.above",
      params: { variable: "Temperatura", limit: "30 °C" },
    });
    expect(
      causeOf(alerta(), regla({ operator: "outside", threshold_low: 10, threshold_high: 30 }), temperatura).key,
    ).toBe("alerts.cause.outside");
  });
  it("el silencio del nodo no depende de una variable", () => {
    expect(causeOf(alerta(), regla({ source: "node_silence" }), temperatura).key).toBe("alerts.cause.nodeSilence");
  });
  it("sin regla ni variable conocida no muestra el código crudo", () => {
    expect(causeOf(alerta(), undefined, temperatura).key).toBe("alerts.cause.variable");
    expect(causeOf(alerta(), undefined, () => undefined)).toEqual({ key: "alerts.cause.unknown" });
  });
  it("formatea el valor en notación local y nunca muestra un vacío como cero", () => {
    expect(formatValue(31.46, temperatura())).toBe("31.5 °C");
    expect(formatValue(null, temperatura())).toBeNull();
    expect(formatValue(undefined, undefined)).toBeNull();
  });
});

describe("rechazos del servidor", () => {
  it("traduce los códigos conocidos y los conflictos", () => {
    expect(problemMessage(409, "high_severity_never_silenced")).toBe("alerts.problem.highNever");
    expect(problemMessage(409, "alert_not_open")).toBe("alerts.problem.notOpen");
    expect(problemMessage(409, undefined)).toBe("alerts.problem.conflict");
    expect(problemMessage(412, undefined)).toBe("alerts.problem.conflict");
    expect(problemMessage(403, undefined)).toBe("alerts.problem.forbidden");
    expect(problemMessage(400, "otro")).toBe("alerts.problem.invalid");
    expect(problemMessage(500, undefined)).toBe("alerts.problem.generic");
  });
  it("escribe la duración del silencio en minutos u horas", () => {
    expect(durationMessage(15)).toEqual({ key: "alerts.minutes", params: { n: 15 } });
    expect(durationMessage(60)).toEqual({ key: "alerts.hours.one" });
    expect(durationMessage(240)).toEqual({ key: "alerts.hours.other", params: { n: 4 } });
  });
});

describe("evento del flujo", () => {
  it("valida la forma mínima de una alerta", () => {
    expect(asAlert(alerta())).not.toBeNull();
    expect(asAlert({ alert_id: "x" })).toBeNull();
    expect(asAlert(alerta({ state: "OPEN" as Alert["state"] }))).toBeNull();
    expect(asAlert(null)).toBeNull();
  });
  it("inserta, reemplaza o retira según el filtro", () => {
    const lista = [alerta({ alert_id: "a1" }), alerta({ alert_id: "a2" })];
    const cerrada = alerta({ alert_id: "a1", state: "closed" });
    expect(upsertAlert(lista, cerrada, (a) => matchesState(a, "active")).map((a) => a.alert_id)).toEqual(["a2"]);
    expect(upsertAlert(lista, cerrada, (a) => matchesState(a, "all"))[0]).toBe(cerrada);
    expect(matchesState(alerta({ state: "closing" }), "active")).toBe(true);
  });
});

describe("alarma local de la regla", () => {
  it("traduce cada opción del contrato a un texto para personas", () => {
    expect(alertsMessages[LOCAL_ALARM[localAlarmOf(regla({ local_alarm: "display" }))]]).toBe(
      "Mensaje en la pantalla del nodo",
    );
    expect(alertsMessages[LOCAL_ALARM[localAlarmOf(regla({ local_alarm: "display_sound" }))]]).toBe("Mensaje y sonido");
  });

  it("sin el campo o con un valor desconocido equivale a no avisar en el lugar", () => {
    expect(localAlarmOf(regla())).toBe("none");
    expect(localAlarmOf(undefined)).toBe("none");
    expect(localAlarmOf(regla({ local_alarm: "siren" as never }))).toBe("none");
  });
});

describe("alerta abierta por enlace", () => {
  const lista = [alerta({ alert_id: "x" }), alerta({ alert_id: "y" })];
  it("aparece al inicio aunque el filtro la excluya", () => {
    const cerrada = alerta({ alert_id: "z", state: "closed" });
    expect(withFocused(lista, cerrada).map((a) => a.alert_id)).toEqual(["z", "x", "y"]);
  });
  it("no se duplica si ya está en la lista", () => {
    expect(withFocused(lista, alerta({ alert_id: "y" })).map((a) => a.alert_id)).toEqual(["x", "y"]);
  });
  it("sin alerta enlazada la lista no cambia", () => {
    expect(withFocused(lista, undefined)).toEqual(lista);
  });
});
