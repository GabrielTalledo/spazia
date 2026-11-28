// Pruebas del dibujo de los cinco tipos de `chart-spec.v1` (FE-110 R3): forma elegida, filas, rejilla horaria y
// geometría del lienzo. Los huecos se conservan como huecos (INV-03).
import { describe, expect, it } from "vitest";
import type { ChartSpec } from "./api";
import { chartKind, chartRows, hasValues, heatScale, hourGrid } from "./chartModel";
import { areaPath, labelled, linePath, nearest, niceScale, segments, xOf, xPositions } from "./plotModel";

type Series = ChartSpec["series"];

const spec = (chart_type: ChartSpec["chart_type"], x_kind: ChartSpec["x_kind"], series: Series): ChartSpec =>
  ({ chart_type, x_kind, title: "Prueba", y_label: "Valor", series }) as ChartSpec;

const hours = (name: string): Series[number] => ({
  name,
  points: [
    ["08h", 1],
    ["09h", null],
    ["18h", 5],
  ],
});

const numbers = (xs: number[]): Series => [{ name: "A", points: xs.map((x): [number, number] => [x, 1]) }];

describe("chartKind", () => {
  it("elige la forma según tipo, eje y cantidad de datos", () => {
    expect(chartKind(spec("line", "time", [hours("A")]))).toBe("line");
    expect(chartKind(spec("line", "category", [hours("A")]))).toBe("plot");
    expect(chartKind(spec("bar", "category", [hours("A")]))).toBe("bars");
    expect(chartKind(spec("bar", "category", [hours("A"), hours("B")]))).toBe("plot");
    expect(chartKind(spec("area", "time", [hours("A")]))).toBe("plot");
    expect(chartKind(spec("scatter", "number", [hours("A")]))).toBe("plot");
    expect(chartKind(spec("heatmap", "category", [hours("A")]))).toBe("heatmap");
  });
});

describe("chartRows", () => {
  it("ordena el eje numérico y lo escribe como número, no como hora", () => {
    const rows = chartRows(spec("scatter", "number", numbers([30, 5])));
    expect(rows.map((r) => r.x)).toEqual(["5", "30"]);
    expect(rows.map((r) => r.at)).toEqual([5, 30]);
  });
  it("reconoce una especificación sin valores", () => {
    expect(hasValues(chartRows(spec("line", "category", [{ name: "A", points: [["x", null]] }])))).toBe(false);
  });
});

describe("hourGrid", () => {
  it("arma 24 posiciones por fila y conserva los huecos", () => {
    const grid = hourGrid(spec("heatmap", "category", [hours("Lunes"), hours("Martes")]));
    expect(grid?.hours).toEqual([8, 9, 18]);
    expect(grid?.short).toEqual(["Lun", "Mar"]);
    expect(grid?.rows[0]).toHaveLength(24);
    expect(grid?.rows[0]?.[9]).toBeNull();
    expect(grid?.rows[0]?.[18]).toBe(5);
  });
  it("cede a la rejilla con rótulos completos si no son horas o los nombres no caben", () => {
    expect(hourGrid(spec("heatmap", "category", [{ name: "Lunes", points: [["Cancha", 1]] }]))).toBeNull();
    expect(hourGrid(spec("heatmap", "category", [hours("Cancha de fútbol")]))).toBeNull();
    expect(hourGrid(spec("heatmap", "category", [hours("Marzo"), hours("Martes")]))).toBeNull();
  });
  it("normaliza la escala entre el menor y el mayor", () => {
    const at = heatScale([2, null, 6]);
    expect([at(2), at(4), at(6)]).toEqual([0, 0.5, 1]);
    expect(heatScale([3, 3])(3)).toBe(1);
  });
});

describe("geometría del lienzo", () => {
  it("usa marcas redondas y parte de cero en barras y áreas", () => {
    expect(niceScale([12, 47], true)).toEqual({ min: 0, max: 60, ticks: [0, 20, 40, 60] });
    const free = niceScale([18.2, 24.9], false);
    expect(free.min).toBeLessThanOrEqual(18.2);
    expect(free.max).toBeGreaterThanOrEqual(24.9);
    expect(niceScale([5, 5], false).ticks.length).toBeGreaterThan(1);
  });
  it("reparte categorías en bandas y valores en proporción", () => {
    const category = chartRows(spec("line", "category", [hours("A")]));
    const [a, b, c] = xPositions(category, 356, false) as [number, number, number];
    expect(b - a).toBeCloseTo(c - b);
    const numeric = chartRows(spec("scatter", "number", numbers([0, 1, 10])));
    const [p, q, r] = xPositions(numeric, 356, false) as [number, number, number];
    expect(r - q).toBeGreaterThan((q - p) * 5);
    const domain = niceScale([18, 29.7], false);
    expect(domain.ticks.every((tick) => Number.isInteger(tick))).toBe(true);
    const [first] = xPositions(chartRows(spec("scatter", "number", numbers([18, 29.7]))), 356, false, domain);
    expect(first).toBeCloseTo(xOf(18, 356, domain));
  });
  it("corta el trazo en los huecos y cierra el área en la base", () => {
    const parts = segments([1, null, 3, 4], [0, 10, 20, 30], (v) => v);
    expect(parts).toHaveLength(2);
    expect(linePath(parts[1]!)).toBe("M20 3L30 4");
    expect(areaPath(parts[1]!, 0)).toBe("M20 3L30 4L30 0L20 0Z");
  });
  it("rotula sin pisar y encuentra la fila más cercana", () => {
    expect(labelled([0, 10, 20, 30, 40], 20)).toEqual([0, 2, 4]);
    expect(nearest([0, 10, 20], 14)).toBe(1);
  });
});
