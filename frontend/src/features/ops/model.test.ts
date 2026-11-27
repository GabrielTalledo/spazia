// Lógica de la salud y el respaldo: alarmas sin nombre técnico, cifras de los objetivos, duraciones y validación del ensayo.
import { describe, expect, it } from "vitest";
import {
  alarmKey,
  bytes,
  draftOf,
  duration,
  sloValue,
  sortAlarms,
  toWrite,
  validateDrill,
  type DrillDraft,
} from "./model";

const base = (over: Partial<DrillDraft> = {}): DrillDraft => ({
  ...draftOf(),
  target: "instancia-nueva",
  startedAt: "2026-11-20T10:00",
  ...over,
});

describe("alarmas", () => {
  it("traduce por sufijo y nunca expone el nombre técnico", () => {
    expect(alarmKey("tesis-spazia-prod-backup-failure")).toBe("ops.alarm.backup");
    expect(alarmKey("tesis-spazia-prod-xyz")).toBe("ops.alarm.other");
  });
  it("ordena primero las activas y al final las sanas", () => {
    const r = sortAlarms([
      { name: "a", state: "ok", since: null },
      { name: "b", state: "insufficient_data", since: null },
      { name: "c", state: "alarm", since: null },
    ]);
    expect(r.map((x) => x.state)).toEqual(["alarm", "insufficient_data", "ok"]);
  });
});

describe("cifras", () => {
  it("la razón se muestra como porcentaje y la unidad se conserva", () => {
    const slo = { code: "x", name: "n", target: "t", window: "w", met: true };
    expect(sloValue({ ...slo, value: 0.9995, unit: "ratio" })).toBe("99.95 %");
    expect(sloValue({ ...slo, value: 1.5, unit: "s" })).toBe("1.5 s");
    expect(sloValue({ ...slo, value: null, unit: "s" })).toBeNull();
  });
  it("duraciones y tamaños legibles", () => {
    expect(duration(45)).toBe("45 s");
    expect(duration(750)).toBe("13 min");
    expect(duration(3900)).toBe("1 h 5 min");
    expect(duration(null)).toBeNull();
    expect(bytes(2048)).toBe("2 KB");
  });
});

describe("ensayo de restauración", () => {
  it("un ensayo en curso solo pide destino e inicio", () => {
    expect(validateDrill(base())).toEqual({});
    expect(validateDrill(base({ target: " " }))).toEqual({ target: "ops.form.err.target" });
  });
  it("aprobar exige fin y medidas dentro del límite", () => {
    const e = validateDrill(base({ outcome: "passed", finishedAt: "2026-11-20T10:20", rtoMin: "31", rpoMin: "2" }));
    expect(e).toEqual({ rtoMin: "ops.form.err.rto" });
    expect(
      validateDrill(base({ outcome: "passed", finishedAt: "2026-11-20T10:20", rtoMin: "25", rpoMin: "5" })),
    ).toEqual({});
    expect(validateDrill(base({ outcome: "failed" }))).toEqual({ finishedAt: "ops.form.err.finished" });
  });
  it("el fin no puede ser anterior al inicio", () => {
    expect(validateDrill(base({ outcome: "failed", finishedAt: "2026-11-20T09:00" }))).toEqual({
      finishedAt: "ops.form.err.order",
    });
  });
  it("convierte minutos a segundos y omite lo vacío", () => {
    const w = toWrite(base({ outcome: "passed", finishedAt: "2026-11-20T10:20", rtoMin: "12,5", rpoMin: "1" }));
    expect(w).toMatchObject({ rto_seconds: 750, rpo_seconds: 60, outcome: "passed", target_label: "instancia-nueva" });
    expect(toWrite(base())).not.toHaveProperty("finished_at");
    expect(toWrite(base())).not.toHaveProperty("notes");
  });
});
