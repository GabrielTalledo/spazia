// Pruebas de las reglas de la vista de detección (SPEC-024 R1, R2, R6, R12–R14, R9).
import { describe, expect, it } from "vitest";
import { DetectionError, type CountQuality } from "./api";
import {
  campaignForm,
  conflictKey,
  fieldError,
  parseManual,
  pct,
  pointerPath,
  qualitySummary,
  quotaExhausted,
  snapshotError,
  VISION_FIELDS,
  zoneProblems,
} from "./model";
import { addPoint, movePoint, polygonIssue, removePoint, rescale, type Px } from "./polygon";

const cuadro: Px[] = [
  [0, 0],
  [100, 0],
  [100, 100],
  [0, 100],
];
const dia = (p: Partial<CountQuality> = {}): CountQuality => ({
  node_id: "n",
  day: "2026-11-01",
  samples: 10,
  expected_samples: 12,
  ratios: { ok: 0.8, low_confidence: 0.1, degraded_light: 0, skipped: 0, fallback: 0, error: 0.1, missing: 0 },
  mean_confidence: 0.6,
  drift_suspected: false,
  ...p,
});

describe("polígono de zona", () => {
  it("acepta un cuadrado y rechaza pocos puntos, cruces y áreas nulas", () => {
    expect(polygonIssue(cuadro)).toBeNull();
    expect(polygonIssue(cuadro.slice(0, 2))).toBe("min");
    expect(
      polygonIssue([
        [0, 0],
        [100, 100],
        [100, 0],
        [0, 100],
      ]),
    ).toBe("cross");
    expect(
      polygonIssue([
        [0, 0],
        [50, 50],
        [100, 100],
      ]),
    ).toBe("area");
  });
  it("añade, mueve y quita puntos sin mutar", () => {
    const base: Px[] = [[1, 1]];
    expect(addPoint(base, [2, 2])).toEqual([
      [1, 1],
      [2, 2],
    ]);
    expect(base).toHaveLength(1);
    expect(movePoint(cuadro, 0, [5, 5])[0]).toEqual([5, 5]);
    expect(removePoint(cuadro, 0)).toHaveLength(3);
  });
  it("reescala al cambiar el ancho de la imagen", () => {
    expect(rescale([[100, 50]], 320, 160)).toEqual([[50, 25]]);
  });
  it("marca nombre inválido, repetido y polígono incompleto por zona", () => {
    const z = (name: string, points = cuadro) => ({ key: name, name, active: true, points });
    expect(zoneProblems([z("a"), z("a"), z("Mal nombre"), z("b", [])])).toEqual([null, "dup", "name", "min"]);
  });
});

describe("parámetros del conteo", () => {
  const campo = (path: string) => VISION_FIELDS.find((f) => f.path === path)!;
  it("comprueba rangos y enteros del contrato", () => {
    expect(fieldError(campo("vision.every_s"), "1")?.key).toBe("detection.params.range");
    expect(fieldError(campo("vision.every_s"), "60")).toBeNull();
    expect(fieldError(campo("vision.every_s"), "6,5")?.key).toBe("detection.field.integer");
    expect(fieldError(campo("vision.min_confidence"), "0,4")).toBeNull();
    expect(fieldError(campo("vision.min_confidence"), "")?.key).toBe("detection.field.number");
    expect(fieldError(campo("schedule.active"), "25:00-26:00")?.key).toBe("detection.field.activeErr");
  });
  it("convierte el puntero del servidor en la ruta del campo", () => {
    expect(pointerPath("/vision/every_s")).toBe("vision.every_s");
  });
});

describe("vista instantánea", () => {
  const problema = {} as never;
  it("traduce cada rechazo a un mensaje y calcula la espera en minutos", () => {
    expect(snapshotError(new DetectionError(409, problema)).key).toBe("detection.err.notOperational");
    expect(snapshotError(new DetectionError(504, problema)).key).toBe("detection.err.noReply");
    expect(snapshotError(new DetectionError(429, problema, 125))).toEqual({ key: "detection.err.quota", min: 3 });
    expect(snapshotError(new DetectionError(429, problema)).key).toBe("detection.err.quotaNow");
    expect(snapshotError(new Error("x")).key).toBe("detection.err.generic");
  });
  it("explica el 409 por su código y, sin código, usa el de la acción", () => {
    const con = (code?: string) => new DetectionError(409, { title: "x", status: 409, code });
    expect(conflictKey(con("zones_not_published"), "detection.val.open")).toBe("detection.err.zonesNotPublished");
    expect(conflictKey(con("agent_params_schema_unavailable"), "detection.params.conflict")).toBe(
      "detection.err.paramsUnavailable",
    );
    expect(conflictKey(con(), "detection.val.open")).toBe("detection.val.open");
    expect(conflictKey(new Error("x"), "detection.val.open")).toBe("detection.val.open");
  });
  it("agota la cuota con la hora o el día en cero", () => {
    const q = { hour_used: 6, hour_limit: 6, day_used: 6, day_limit: 20, resets_at: "2026-11-01T10:00:00Z" };
    expect(quotaExhausted(q)).toBe(true);
    expect(quotaExhausted({ ...q, hour_used: 5 })).toBe(false);
  });
});

describe("campañas de validación", () => {
  const ahora = Date.parse("2026-11-01T10:00:00");
  const form = { nodeId: "n", name: " Mañana ", every: "15", sessions: [{ start: "2026-11-02T09:00", min: "10" }] };
  it("arma el cuerpo con duración en segundos", () => {
    const body = campaignForm(form, ahora);
    expect(body?.name).toBe("Mañana");
    expect(body?.sessions[0]?.duration_s).toBe(600);
  });
  it("rechaza sesiones pasadas, intervalo fuera de rango y nombre vacío", () => {
    expect(campaignForm({ ...form, sessions: [{ start: "2026-10-01T09:00", min: "10" }] }, ahora)).toBeNull();
    expect(campaignForm({ ...form, every: "4" }, ahora)).toBeNull();
    expect(campaignForm({ ...form, name: "  " }, ahora)).toBeNull();
    expect(campaignForm({ ...form, sessions: [{ start: "2026-11-02T09:00", min: "61" }] }, ahora)).toBeNull();
  });
  it("exige enteros de 0 a 500 en el conteo manual", () => {
    expect(parseManual({ a: "3", b: "0" })).toEqual({ a: 3, b: 0 });
    expect(parseManual({ a: "" })).toBeNull();
    expect(parseManual({ a: "501" })).toBeNull();
    expect(parseManual({ a: "1,5" })).toBeNull();
  });
});

describe("calidad del conteo", () => {
  it("no cuenta como cero los días sin confianza", () => {
    const r = qualitySummary([dia(), dia({ mean_confidence: null })]);
    expect(r.confidence).toBeCloseTo(0.6);
    expect(qualitySummary([dia({ mean_confidence: null })]).confidence).toBeNull();
  });
  it("cuenta los días con deriva y formatea porcentajes", () => {
    expect(qualitySummary([dia({ drift_suspected: true }), dia()]).driftDays).toBe(1);
    expect(pct(0.8)).not.toBeNull();
    expect(pct(null)).toBeNull();
  });
});
