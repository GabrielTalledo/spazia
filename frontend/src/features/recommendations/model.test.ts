import { describe, expect, it } from "vitest";
import type { Recommendation } from "./api";
import { recommendationsMessages } from "./messages";
import { INDEX_LEVEL, LEVEL, indexView, ruleOf, shouldRefresh, sortRecommendations, stillValid } from "./model";

const consejo = (p: Partial<Recommendation> = {}): Recommendation => ({
  code: "hydration",
  level: "info",
  message: "Bebe agua con frecuencia.",
  ...p,
});

const CODIGOS = ["sunscreen", "sunglasses", "long_sleeves", "shade_break", "hydration", "no_recent_data", "otra"];

describe("catálogo de recomendaciones", () => {
  it("toda clave de los mapas existe en el catálogo", () => {
    const claves = [
      ...Object.values(LEVEL).map((l) => l.key),
      ...Object.values(INDEX_LEVEL).map((l) => l.key),
      ...CODIGOS.flatMap((c) => {
        const r = ruleOf(c);
        return r.source ? [r.key, r.source] : [r.key];
      }),
    ];
    for (const k of claves) expect(recommendationsMessages).toHaveProperty([k]);
  });
  it("un código desconocido se nombra de forma genérica y sin fuente", () => {
    expect(ruleOf("regla_nueva")).toEqual({ key: "recs.rule.other", source: null });
    expect(ruleOf("toString").key).toBe("recs.rule.other");
  });
});

describe("orden y vigencia", () => {
  it("ordena por importancia y conserva el orden del servidor a igual nivel", () => {
    const lista = [
      consejo({ code: "a" }),
      consejo({ code: "b", level: "warning" }),
      consejo({ code: "c" }),
      consejo({ code: "d", level: "caution" }),
    ];
    expect(sortRecommendations(lista).map((r) => r.code)).toEqual(["b", "d", "a", "c"]);
  });
  it("descarta los consejos vencidos", () => {
    const ahora = Date.parse("2026-11-26T12:00:00Z");
    const lista = [
      consejo({ code: "vigente", valid_until: "2026-11-26T13:00:00Z" }),
      consejo({ code: "vencido", valid_until: "2026-11-26T11:00:00Z" }),
      consejo({ code: "sin_limite", valid_until: null }),
    ];
    expect(stillValid(lista, ahora).map((r) => r.code)).toEqual(["vigente", "sin_limite"]);
  });
  it("relee solo con datos de más de un minuto", () => {
    expect(shouldRefresh(0, 59_999)).toBe(false);
    expect(shouldRefresh(0, 60_000)).toBe(true);
  });
});

describe("índice de condición", () => {
  it("indica el nivel, qué lo determina y el escalón por ocupación", () => {
    const v = indexView({
      level: "very_high",
      determined_by: "uv",
      uv_level: "very_high",
      heat_level: "moderate",
      occupancy_step: true,
    });
    expect(v.level?.key).toBe("recs.index.level.veryHigh");
    expect(v.by).toBe("recs.index.byUv");
    expect(v.heat).toBe("recs.index.level.moderate");
    expect(v.step).toBe(true);
  });
  it("sin índice no inventa un nivel", () => {
    expect(indexView(null)).toEqual({ level: null, by: null, uv: null, heat: null, step: false });
    expect(indexView({ level: null, determined_by: null, occupancy_step: true }).step).toBe(false);
  });
});
