// Capas del mapa (FE-50, SD-02): tramo por valor, valor por capa y reglas de los rangos.
import { describe, expect, it } from "vitest";
import { bandFor, bandsFromCuts, bandsProblem, cutsOf, layerReading, levelFill, type MapBand } from "./layers";

const IUV: MapBand[] = [
  { to: 3, level: "low" },
  { from: 3, to: 6, level: "moderate" },
  { from: 6, to: 8, level: "high" },
  { from: 8, to: 11, level: "very_high" },
  { from: 11, level: "extreme" },
];

describe("layers", () => {
  it("ubica el valor en su tramo [from, to)", () => {
    expect(bandFor(2.9, IUV)?.level).toBe("low");
    expect(bandFor(3, IUV)?.level).toBe("moderate");
    expect(bandFor(11, IUV)?.level).toBe("extreme");
    expect(bandFor(null, IUV)).toBeNull();
  });

  it("lee la ocupación como fracción del aforo y nunca convierte la falta de dato en cero", () => {
    const c = {
      space_id: "a",
      version: 1,
      variables: [{ code: "temp_c", value: 30, ts: "2026-11-26T10:00:00Z", stale: true }],
      occupancy: { count: 30, level: "medium" as const, ts: "2026-11-26T10:00:00Z" },
    };
    expect(layerReading("occupancy", c, 120).value).toBe(0.25);
    expect(layerReading("occupancy", c, undefined).value).toBeNull();
    expect(layerReading("temperature", c, 120)).toMatchObject({ value: null, stale: true });
    expect(layerReading("uv", c, 120).value).toBeNull();
  });

  it("aplica las reglas del servidor a los tramos", () => {
    expect(bandsProblem(IUV)).toBeNull();
    expect(bandsProblem([])).toBe("empty");
    expect(
      bandsProblem([
        { from: 0, to: 3, level: "low" },
        { from: 3, level: "high" },
      ]),
    ).toBe("edges");
    expect(
      bandsProblem([
        { to: 3, level: "low" },
        { from: 4, level: "high" },
      ]),
    ).toBe("gap");
    expect(
      bandsProblem([
        { to: 3, level: "low" },
        { from: 3, to: 2, level: "moderate" },
        { from: 2, level: "high" },
      ]),
    ).toBe("order");
  });

  it("rehace los tramos desde los cortes", () => {
    expect(bandsFromCuts(["low", "moderate", "high", "very_high", "extreme"], cutsOf(IUV))).toEqual(IUV);
  });

  it("toma el color de los tokens", () => {
    expect(levelFill("uv", "very_high")).toBe("var(--cat-iuv-very-high)");
    expect(levelFill("temperature", "extreme")).toBe("var(--cat-heat-extreme-danger)");
    expect(levelFill("occupancy", "moderate")).toBe("var(--warn)");
  });
});
