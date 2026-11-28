// Geometría pura del lienzo de gráficos del asistente (FE-110 R3): escalas, marcas y trazos. Base: la idea del
// constructor de gráficos del prototipo (línea, área, barras y dispersión; los huecos cortan la serie), sin librerías.
import type { ChartRow } from "./chartModel";

export const MARGIN = { left: 46, right: 10, top: 8, bottom: 22 };

/** Marcas redondas que cubren el rango; con `zero` (barras y áreas) la base es siempre el cero. */
export function niceScale(values: readonly number[], zero: boolean): { min: number; max: number; ticks: number[] } {
  let min = values.length ? Math.min(...values) : 0;
  let max = values.length ? Math.max(...values) : 1;
  if (zero) {
    min = Math.min(0, min);
    max = Math.max(0, max);
  }
  if (min === max) {
    max = min + 1;
    if (!zero) min -= 1;
  }
  const raw = (max - min) / 4;
  const magnitude = 10 ** Math.floor(Math.log10(raw));
  const step = ([1, 2, 2.5, 5, 10].find((m) => m * magnitude >= raw) ?? 10) * magnitude;
  const low = Math.floor(min / step + 1e-9) * step;
  const high = Math.ceil(max / step - 1e-9) * step;
  const count = Math.round((high - low) / step);
  const ticks = Array.from({ length: count + 1 }, (_, i) => +(low + i * step).toFixed(10));
  return { min: ticks[0]!, max: ticks.at(-1)!, ticks };
}

/**
 * Centro horizontal de cada fila: bandas iguales en barras y categorías; proporcional al valor en tiempo y número.
 */
export function xPositions(
  rows: readonly ChartRow[],
  width: number,
  banded: boolean,
  domain?: { min: number; max: number },
): number[] {
  const inner = Math.max(1, width - MARGIN.left - MARGIN.right);
  const numeric = !banded && rows.every((r) => r.at !== null);
  if (!numeric) {
    const band = inner / Math.max(1, rows.length);
    return rows.map((_, i) => MARGIN.left + band * (i + 0.5));
  }
  const first = domain?.min ?? rows[0]?.at ?? 0;
  const span = (domain?.max ?? rows.at(-1)?.at ?? 0) - first;
  const pad = 6;
  return rows.map((r) =>
    span > 0 ? MARGIN.left + pad + ((r.at! - first) / span) * (inner - pad * 2) : MARGIN.left + inner / 2,
  );
}

/** Posición horizontal de un valor dentro del mismo dominio que usa `xPositions`. */
export function xOf(value: number, width: number, domain: { min: number; max: number }): number {
  const inner = Math.max(1, width - MARGIN.left - MARGIN.right);
  const pad = 6;
  return MARGIN.left + pad + ((value - domain.min) / (domain.max - domain.min)) * (inner - pad * 2);
}

/** Índices que llevan rótulo en el eje X sin pisarse; `gap` es la distancia mínima entre centros. */
export function labelled(positions: readonly number[], gap: number): number[] {
  const out: number[] = [];
  let last = -Infinity;
  positions.forEach((x, i) => {
    if (x - last < gap) return;
    out.push(i);
    last = x;
  });
  return out;
}

export function nearest(positions: readonly number[], x: number): number {
  let best = 0;
  positions.forEach((p, i) => {
    if (Math.abs(p - x) < Math.abs(positions[best]! - x)) best = i;
  });
  return best;
}

export type Point = [number, number];

/** Tramos continuos de una serie: un valor ausente corta el trazo (nunca baja a cero). */
export function segments(values: readonly (number | null)[], xs: readonly number[], y: (v: number) => number) {
  const out: Point[][] = [];
  let current: Point[] = [];
  values.forEach((v, i) => {
    if (v === null) {
      if (current.length) out.push(current);
      current = [];
    } else current.push([xs[i]!, y(v)]);
  });
  if (current.length) out.push(current);
  return out;
}

const round = (n: number) => Math.round(n * 100) / 100;
export const linePath = (points: readonly Point[]) =>
  points.map(([x, y], i) => `${i ? "L" : "M"}${round(x)} ${round(y)}`).join("");
export const areaPath = (points: readonly Point[], base: number) =>
  `${linePath(points)}L${round(points.at(-1)![0])} ${round(base)}L${round(points[0]![0])} ${round(base)}Z`;

/** Forma del marcador según la serie: la distinción no depende solo del color (WCAG 1.4.1). */
export function marker(index: number, x: number, y: number, r = 3.5): string {
  const shapes = [
    `M${x - r} ${y}a${r} ${r} 0 1 0 ${r * 2} 0a${r} ${r} 0 1 0 ${-r * 2} 0Z`,
    `M${x - r} ${y - r}h${r * 2}v${r * 2}h${-r * 2}Z`,
    `M${x} ${y - r * 1.3}L${x + r * 1.3} ${y}L${x} ${y + r * 1.3}L${x - r * 1.3} ${y}Z`,
    `M${x} ${y - r * 1.2}L${x + r * 1.2} ${y + r}L${x - r * 1.2} ${y + r}Z`,
  ];
  return shapes[index % shapes.length]!;
}
