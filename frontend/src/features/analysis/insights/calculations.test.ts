// Cálculos y reglas de decisión del análisis (CAMBIO-022, DPR-137): lo que falta no cuenta como cero, la noche no es
// «UV bajo», las relaciones exigen datos suficientes y las franjas salen del horario del espacio.
import { describe, expect, it } from "vitest";
import {
  coverage,
  dewPoint,
  length,
  occupancyGrid,
  previousRange,
  profile,
  profileFacts,
  rangeError,
  relations,
  strength,
  weeklySlot,
} from "./data";
import { decide } from "./decide";
import { analysis, at, day } from "./fixture";
import { onlyVariables, topLevel } from "./scales";
import { extreme, minutesAbove, summary } from "./summary";

const point = (d: number, h: number, mean: number) => ({ ts: at(d, h), mean, min: mean, max: mean, minutes: 60 });

describe("periodos", () => {
  it("el anterior tiene el mismo largo y termina la víspera", () => {
    const range = { from: "2026-11-08", to: "2026-11-14" };
    expect(length(range)).toBe(7);
    expect(previousRange(range)).toEqual({ from: "2026-11-01", to: "2026-11-07" });
  });

  it("rechaza un rango incompleto, invertido o de más de 31 días", () => {
    expect(rangeError({ from: "", to: "2026-11-14" })).toBe("missing");
    expect(rangeError({ from: "2026-11-15", to: "2026-11-14" })).toBe("order");
    expect(rangeError({ from: "2026-10-01", to: "2026-11-01" })).toBe("long");
    expect(rangeError({ from: "2026-10-02", to: "2026-11-01" })).toBeNull();
  });
});

describe("perfil y suficiencia", () => {
  it("una hora sin datos queda como hueco y no como cero", () => {
    const stats = profile([point(0, 8, 10), point(1, 8, 20)], "America/Lima");
    expect(stats[8]).toMatchObject({ n: 2, p50: 15 });
    expect(stats[9]).toMatchObject({ n: 0, p10: null, p50: null, p90: null });
  });

  it("la hora más baja del UV se busca solo de día y las subidas, entre horas seguidas", () => {
    const stats = profile([point(0, 2, 0), point(0, 7, 1), point(0, 8, 5), point(0, 11, 3)], "America/Lima");
    const facts = profileFacts(stats, "uv_index");
    expect(facts.low?.hour).toBe(7);
    expect(facts.peak?.hour).toBe(8);
    expect(facts.rise).toEqual({ from: 7, to: 8, delta: 4 });
    expect(facts.fall).toBeNull();
  });

  it("lo más bajo solo sale de días con cobertura suficiente", () => {
    const a = analysis(2);
    a.days = [day(0, "temperature", { min: 5, covered_minutes: 600 }), day(1, "temperature", { min: 18 })];
    expect(extreme(a, "temperature", "min")?.min).toBe(18);
    expect(coverage(a, "temperature")).toBeCloseTo((600 + 1440) / 2880);
    expect(coverage(a, "uv_index")).toBeNull();
  });

  it("sin minutos medidos el tiempo sobre el umbral queda sin dato", () => {
    const a = analysis(1);
    a.days = [day(0, "uv_index", { minutes: 0, minutes_above: 0 })];
    expect(minutesAbove(a, "uv_index")).toBeNull();
    expect(summary(a).find((c) => c.id === "uvHigh")).toMatchObject({ value: null, delta: null, days: 0 });
  });
});

describe("rocío, relaciones y ocupación", () => {
  it("con el aire saturado el rocío iguala a la temperatura y sin humedad no se calcula", () => {
    expect(dewPoint(20, 100)).toBeCloseTo(20, 5);
    expect(dewPoint(20, 0)).toBeNull();
  });

  it("con menos de 30 horas pareadas no se mide la relación", () => {
    const few = relations(analysis(1)).find((r) => r.x === "uv_index" && r.y === "temperature")!;
    expect(few).toMatchObject({ n: 12, r: null });
    const enough = relations(analysis(4)).find((r) => r.x === "uv_index" && r.y === "temperature")!;
    expect(enough.n).toBe(48);
    expect(enough.r).not.toBeNull();
    expect([strength(0.1), strength(-0.5), strength(0.9)]).toEqual(["none", "moderate", "veryStrong"]);
  });

  it("la franja semanal exige tres semanas y el filtro de ocupación usa la condición alta", () => {
    expect(weeklySlot(analysis(14), ["uv"])).toBeNull();
    expect(weeklySlot(analysis(21), ["uv"])).toMatchObject({ condition: "uv", times: 3, weeks: 3 });
    const grid = occupancyGrid(analysis(7), "uv");
    expect(grid[0]![12]).toBe(15);
    expect(grid[0]![9]).toBeNull();
  });
});

describe("para decidir", () => {
  it("separa franjas críticas y favorables del horario y propone acciones", () => {
    const d = decide(analysis(7));
    expect(d.critical).toEqual([{ from: 12, to: 14, conditions: ["uv", "temperature"], people: 15 }]);
    expect(d.favourable.every((s) => !s.conditions.length && s.from >= 7 && s.to <= 22)).toBe(true);
    expect(d.actions).toEqual(["shade", "hydration", "reschedule", "capacity", "alert"]);
  });

  it("en un recinto cerrado sugiere ventilar y sin tipo indicado no asume ninguno", () => {
    expect(decide(analysis(7, { enclosure: "closed" })).actions[0]).toBe("ventilation");
    expect(decide(analysis(7, { enclosure: null })).actions[0]).toBe("comfort");
  });

  it("sin datos no inventa franjas ni acciones", () => {
    expect(decide(analysis(7, { series: [] }))).toEqual({ favourable: [], critical: [], actions: [], hours: 0 });
  });
});

describe("variables y categorías", () => {
  it("al ocultar una variable se retiran sus datos y lo que dependía de ella", () => {
    const a = onlyVariables(analysis(2), new Set(["uv_index"]));
    expect(a.days.some((d) => d.variable === "uv_index")).toBe(false);
    expect(a.episodes).toEqual([]);
    expect(a.occupancy_conditions).toEqual([]);
  });

  it("la categoría del día es la más alta con algún minuto", () => {
    const categories = [
      { level: "very_high", minutes: 0 },
      { level: "high", minutes: 3 },
      { level: "low", minutes: 900 },
    ];
    expect(topLevel("uv_index", categories)).toBe("high");
    expect(topLevel("uv_index", [])).toBeNull();
  });
});
