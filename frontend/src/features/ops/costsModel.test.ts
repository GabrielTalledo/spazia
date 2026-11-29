import { describe, expect, it } from "vitest";
import type { CostSummary } from "./api";
import {
  budgetTone,
  budgetUse,
  byAmount,
  byService,
  currentMonth,
  MONTH_FORMAT,
  projection,
  serviceKey,
} from "./costsModel";

const resumen = (p: Partial<CostSummary>): CostSummary => ({
  month: "2026-11",
  items: [],
  total_usd: 30,
  budget_usd: 100,
  ...p,
});

describe("costos", () => {
  it("proyecta de forma lineal al cierre del mes en curso", () => {
    const hoy = new Date(2026, 10, 10);
    expect(projection(resumen({ total_usd: 30 }), hoy)).toBeCloseTo(90);
  });
  it("un mes cerrado proyecta su propio total y sin total no hay proyección", () => {
    const hoy = new Date(2026, 10, 10);
    expect(projection(resumen({ month: "2026-09", total_usd: 42 }), hoy)).toBe(42);
    expect(projection(resumen({ total_usd: null }), hoy)).toBeNull();
  });
  it("marca el uso del presupuesto con su tono", () => {
    expect(budgetUse(50, 100)).toBe(0.5);
    expect(budgetUse(50, 0)).toBeNull();
    expect([budgetTone(0.5), budgetTone(0.85), budgetTone(1.2), budgetTone(null)]).toEqual([
      "ok",
      "warn",
      "critical",
      "nodata",
    ]);
  });
  it("traduce los servicios de la nube y nunca deja pasar un nombre desconocido", () => {
    expect(serviceKey("Amazon Relational Database Service")).toBe("costs.service.database");
    expect(serviceKey("AWS Lambda")).toBe("costs.service.functions");
    expect(serviceKey("xyz-interno")).toBe("costs.service.other");
  });
  it("ordena de mayor a menor gasto y deja al final lo que no tiene cifra", () => {
    const orden = byAmount([
      { service: "a", amount_usd: null, basis: "estimated" },
      { service: "b", amount_usd: 2, basis: "measured" },
      { service: "c", amount_usd: 9, basis: "measured" },
    ]).map((i) => i.service);
    expect(orden).toEqual(["c", "b", "a"]);
  });
  it("junta en una fila los servicios que comparten nombre visible", () => {
    const filas = byService([
      { service: "xyz-uno", amount_usd: 1, basis: "measured" },
      { service: "xyz-dos", amount_usd: 2, basis: "estimated" },
      { service: "xyz-tres", amount_usd: null, basis: "measured" },
    ]);
    expect(filas).toHaveLength(1);
    expect(filas[0]).toMatchObject({ label: "costs.service.other", amount_usd: 3, basis: "estimated" });
    expect(filas[0]?.projected_usd).toBeNull();
  });
  it("valida el mes y da el de hoy", () => {
    expect(currentMonth(new Date(2026, 0, 5))).toBe("2026-01");
    expect(MONTH_FORMAT.test("2026-13")).toBe(false);
    expect(MONTH_FORMAT.test("2026-11")).toBe(true);
  });
});
