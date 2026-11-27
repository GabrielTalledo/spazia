// Reglas de la vista de estadísticas: periodo, resolución automática, último valor sin inventar ceros (INV-03),
// validación y semáforo de metas (FE-86), matriz del mapa de calor (FE-76) y nombre del archivo exportado (FE-48).
import { describe, expect, it } from "vitest";
import { registerMessages, t } from "../../i18n";
import { fileNameFrom, type IndicatorValue } from "./api";
import { statsMessages } from "./messages";
import {
  autoGranularity,
  formatDuration,
  heatMatrix,
  intensity,
  lastValue,
  longestGaps,
  meanCompleteness,
  previewLight,
  resolveRange,
  stateKey,
  validateGoal,
} from "./model";

registerMessages(statsMessages);
const H = 3_600_000;
const v = (day: string, value: number | null, completeness = 1): IndicatorValue => ({
  indicator_code: "a",
  day,
  value,
  completeness,
});

describe("periodo y resolución", () => {
  const ahora = Date.parse("2026-11-26T15:00:00Z");
  it("usa 7 días por defecto y respeta los atajos", () => {
    const r = resolveRange(new URLSearchParams(), ahora);
    expect(r.key).toBe("7d");
    expect(Date.parse(r.to) - Date.parse(r.from)).toBe(7 * 24 * H);
    expect(resolveRange(new URLSearchParams({ range: "24h" }), ahora).key).toBe("24h");
    expect(resolveRange(new URLSearchParams({ range: "nada" }), ahora).key).toBe("7d");
  });
  it("acepta fechas propias y cubre el día final completo", () => {
    const r = resolveRange(new URLSearchParams({ from: "2026-11-01", to: "2026-11-03" }), ahora);
    expect(r.key).toBe("custom");
    expect(Date.parse(r.to) - Date.parse(r.from)).toBe(3 * 24 * H);
  });
  it("ignora un periodo invertido", () => {
    expect(resolveRange(new URLSearchParams({ from: "2026-11-05", to: "2026-11-01" }), ahora).key).toBe("7d");
  });
  it("elige minuto, hora o día según la amplitud", () => {
    const de = (horas: number) => ({ from: new Date(0).toISOString(), to: new Date(horas * H).toISOString() });
    expect(autoGranularity(de(24))).toBe("minute");
    expect(autoGranularity(de(48))).toBe("minute");
    expect(autoGranularity(de(7 * 24))).toBe("hour");
    expect(autoGranularity(de(90 * 24))).toBe("day");
  });
});

describe("valores de indicadores", () => {
  it("toma el último día con valor y no convierte la ausencia en cero", () => {
    const vals = [v("2026-11-02", null), v("2026-11-01", 3)];
    expect(lastValue(vals, "a")?.value).toBe(3);
    expect(lastValue([v("2026-11-01", null)], "a")).toBeNull();
    expect(lastValue(vals, "otro")).toBeNull();
  });
  it("promedia la completitud del periodo", () => {
    expect(meanCompleteness([v("2026-11-01", 1, 1), v("2026-11-02", null, 0.5)], "a")).toBe(0.75);
    expect(meanCompleteness([], "a")).toBeNull();
  });
});

describe("metas", () => {
  it("valida el orden de los umbrales según el sentido", () => {
    expect(validateGoal({ direction: "higher_is_better", warn_value: 80, alert_value: 60 })).toBeNull();
    expect(validateGoal({ direction: "higher_is_better", warn_value: 50, alert_value: 60 })).toBe(
      "stats.goal.higherOrder",
    );
    expect(validateGoal({ direction: "lower_is_better", warn_value: 10, alert_value: 5 })).toBe(
      "stats.goal.lowerOrder",
    );
    expect(validateGoal({ direction: "lower_is_better", warn_value: NaN, alert_value: 5 })).toBe(
      "stats.goal.notNumber",
    );
  });
  it("previsualiza la luz del semáforo", () => {
    const alto = { direction: "higher_is_better" as const, warn_value: 80, alert_value: 60 };
    expect(previewLight(90, alto)).toBe("green");
    expect(previewLight(70, alto)).toBe("amber");
    expect(previewLight(60, alto)).toBe("red");
    expect(previewLight(null, alto)).toBe("none");
    const bajo = { direction: "lower_is_better" as const, warn_value: 5, alert_value: 10 };
    expect(previewLight(2, bajo)).toBe("green");
    expect(previewLight(7, bajo)).toBe("amber");
    expect(previewLight(12, bajo)).toBe("red");
  });
});

describe("mapa de calor y huecos", () => {
  it("arma lunes a domingo por hora, con pico y sin dato como vacío", () => {
    const m = heatMatrix([
      { weekday: 1, hour: 8, p10: 1, p50: 2, p90: 3, n: 4 },
      { weekday: 7, hour: 10, p10: 1, p50: 9, p90: 12, n: 4 },
      { weekday: 3, hour: 9, p10: null, p50: null, p90: null, n: 0 },
    ]);
    expect(m.hours).toEqual([8, 9, 10]);
    expect(m.rows[0][8]).toBe(2);
    expect(m.rows[2][9]).toBeNull();
    expect(m.peak).toEqual({ weekday: 7, hour: 10, value: 9 });
    expect(intensity(9, m.min, m.max)).toBe(1);
    expect(intensity(5, 5, 5)).toBe(0.5);
  });
  it("muestra 7 a 21 cuando no hay datos", () => {
    const m = heatMatrix([]);
    expect(m.hours[0]).toBe(7);
    expect(m.hours.at(-1)).toBe(21);
    expect(m.peak).toBeNull();
  });
  it("ordena huecos por duración y la escribe en claro", () => {
    const gaps = [
      { from: "2026-11-01T00:00:00Z", to: "2026-11-01T00:10:00Z" },
      { from: "2026-11-01T01:00:00Z", to: "2026-11-01T02:30:00Z" },
    ];
    expect(longestGaps(gaps)[0].from).toBe("2026-11-01T01:00:00Z");
    expect(formatDuration(gaps[1].from, gaps[1].to)).toBe("1 h 30 min");
    expect(formatDuration(gaps[0].from, gaps[0].to)).toBe("10 min");
  });
});

describe("textos y archivos", () => {
  it("traduce estados de reserva y agrupa los desconocidos", () => {
    expect(t(stateKey("cancelled"))).toBe("Canceladas");
    expect(t(stateKey("raro"))).toBe("Otros estados");
  });
  it("toma el nombre del archivo de Content-Disposition", () => {
    expect(fileNameFrom('attachment; filename="lecturas.csv"', "x.csv")).toBe("lecturas.csv");
    expect(fileNameFrom(null, "x.xlsx")).toBe("x.xlsx");
  });
});
