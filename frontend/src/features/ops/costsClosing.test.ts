// Pruebas de la proyección del servidor en costos (FE-93, R10): manda la del servidor y, sin ella, el cálculo lineal propio.
import { describe, expect, it } from "vitest";
import type { CostSummary } from "./api";
import { asOf, closing } from "./costsModel";

const mes = "2026-11";
const resumen = (over: Partial<CostSummary>): CostSummary => ({
  month: mes,
  items: [],
  total_usd: 3,
  budget_usd: 100,
  ...over,
});

describe("closing", () => {
  it("usa el cierre calculado por el servidor", () => {
    expect(closing(resumen({ projected_total_usd: 9 }), new Date(2026, 10, 10))).toBe(9);
  });
  it("sin dato del servidor proyecta con el ritmo del mes (día 10 de 30)", () => {
    expect(closing(resumen({}), new Date(2026, 10, 10))).toBeCloseTo(9, 6);
  });
  it("sin gasto no hay cierre", () => {
    expect(closing(resumen({ total_usd: null }), new Date(2026, 10, 10))).toBeNull();
  });
});

describe("asOf", () => {
  it("escribe la fecha del dato o nada", () => {
    expect(asOf(null)).toBeNull();
    expect(asOf("2026-11-27T15:00:00Z")).toMatch(/2026/);
  });
});
