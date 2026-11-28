// Modelo puro de la especificación de gráfico del asistente (T-19, FE-110 R3): filas alineadas por eje X para dibujar y
// para la tabla alternativa, y forma de dibujo según tipo y datos. Los huecos quedan como huecos, nunca como cero (INV-03).
import { formatNumber } from "../../routes/panel/lib/format";
import type { ChartSpec } from "./api";
import { day, moment } from "./present";

export interface ChartRow {
  x: string;
  time: number | null;
  /** Posición numérica en el eje X (segundos o número); `null` en categorías. */
  at: number | null;
  values: (number | null)[];
}

/** `line`: serie temporal del catálogo (uPlot); `bars`: pocas categorías; `plot`: lienzo propio; `heatmap`: rejilla. */
export type ChartKind = "line" | "bars" | "plot" | "heatmap";

/** Hasta aquí una sola serie de barras se lee mejor como lista horizontal con rótulos completos. */
const LIST_MAX = 8;

export const chartKind = (spec: ChartSpec): ChartKind => {
  if (spec.chart_type === "heatmap") return "heatmap";
  if (spec.chart_type === "line" && spec.x_kind === "time") return "line";
  if (spec.chart_type === "bar" && spec.series.length === 1 && spec.series[0]!.points.length <= LIST_MAX) return "bars";
  return "plot";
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
  if (kind === "number" && typeof x === "number") return formatNumber(x, Number.isInteger(x) ? 0 : 2);
  return text;
}

export function chartRows(spec: ChartSpec): ChartRow[] {
  const rows = new Map<string, ChartRow>();
  spec.series.forEach((series, index) => {
    for (const [x, value] of series.points) {
      const id = String(x);
      const time = spec.x_kind === "time" ? seconds(x) : null;
      const row = rows.get(id) ?? {
        x: xText(x, spec.x_kind),
        time,
        at: spec.x_kind === "number" && typeof x === "number" ? x : time,
        values: spec.series.map(() => null),
      };
      row.values[index] = value;
      rows.set(id, row);
    }
  });
  const list = [...rows.values()];
  const ordered = spec.x_kind === "time" || spec.x_kind === "number";
  return ordered ? list.sort((a, b) => (a.at ?? 0) - (b.at ?? 0)) : list;
}

export const hasValues = (rows: readonly ChartRow[]) => rows.some((r) => r.values.some((v) => v !== null));

const HOUR = /^([01]?\d|2[0-3])(?::00| ?h)?$/;

/**
 * Datos para el mapa de calor del catálogo (hora del día en columnas, una fila por serie). Devuelve `null` si las
 * categorías no son horas o los nombres de fila no caben abreviados: entonces se dibuja la rejilla con rótulos completos.
 */
export function hourGrid(spec: ChartSpec) {
  const names = spec.series.map((s) => s.name);
  const short = names.map((n) => n.slice(0, 3));
  if (names.some((n) => n.length > 10) || new Set(short).size !== short.length) return null;
  const hours = new Set<number>();
  const rows: (number | null)[][] = [];
  for (const series of spec.series) {
    const row: (number | null)[] = Array.from({ length: 24 }, () => null);
    for (const [x, value] of series.points) {
      const match = HOUR.exec(String(x));
      if (!match) return null;
      const hour = Number(match[1]);
      hours.add(hour);
      row[hour] = value;
    }
    rows.push(row);
  }
  return { hours: [...hours].sort((a, b) => a - b), rows, short, names };
}

/** Rango de los valores presentes y posición relativa (0 a 1) para la escala secuencial. */
export function heatScale(values: readonly (number | null)[]) {
  const present = values.filter((v): v is number => v !== null);
  const min = Math.min(...present);
  const max = Math.max(...present);
  return (v: number) => (max > min ? (v - min) / (max - min) : 1);
}
