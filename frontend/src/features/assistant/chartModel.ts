// Modelo puro de la especificación de gráfico del asistente (T-19, FE-74): filas alineadas por eje X para dibujar y
// para la tabla alternativa. Los huecos quedan como huecos, nunca como cero (INV-03).
import type { ChartSpec } from "./api";
import { day, hourLabel, moment } from "./present";

export interface ChartRow {
  x: string;
  time: number | null;
  values: (number | null)[];
}

export const chartKind = (spec: ChartSpec): "line" | "bars" | "table" => {
  if (spec.chart_type === "line" || spec.chart_type === "area") return spec.x_kind === "time" ? "line" : "table";
  return spec.chart_type === "bar" && spec.series.length === 1 ? "bars" : "table";
};

function seconds(x: unknown): number | null {
  const time = typeof x === "number" ? x : Date.parse(String(x)) / 1000;
  return Number.isFinite(time) ? time : null;
}

export function xText(x: unknown, kind: ChartSpec["x_kind"]): string {
  const text = String(x);
  if (kind === "time") {
    if (/^\d{4}-\d{2}-\d{2}$/.test(text)) return day(text);
    return Number.isNaN(Date.parse(text)) ? text : moment(text);
  }
  if (kind === "number" && typeof x === "number" && Number.isInteger(x) && x >= 0 && x < 24) return hourLabel(x);
  return text;
}

export function chartRows(spec: ChartSpec): ChartRow[] {
  const rows = new Map<string, ChartRow>();
  spec.series.forEach((series, index) => {
    for (const [x, value] of series.points) {
      const id = String(x);
      const row = rows.get(id) ?? {
        x: xText(x, spec.x_kind),
        time: spec.x_kind === "time" ? seconds(x) : null,
        values: spec.series.map(() => null),
      };
      row.values[index] = value;
      rows.set(id, row);
    }
  });
  const list = [...rows.values()];
  return spec.x_kind === "time" ? list.sort((a, b) => (a.time ?? 0) - (b.time ?? 0)) : list;
}
