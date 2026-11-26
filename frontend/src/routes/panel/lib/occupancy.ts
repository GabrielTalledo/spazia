// Datos de ocupación para dibujar y tabular (SPEC-008 R5, R7): un punto sin lecturas válidas es un hueco, nunca un cero (INV-03).
import type { OccupancyPoint } from "../../../api/endpoints";
import { summarize } from "../../../charts/summarize";

export const isGap = (p: OccupancyPoint) => p.mean === null || p.n_valid === 0;

export function occupancyChart(points: OccupancyPoint[]) {
  return {
    times: points.map((p) => Date.parse(p.ts) / 1000),
    values: points.map((p) => (isGap(p) ? null : p.mean)),
  };
}

export function occupancySummary(points: OccupancyPoint[]) {
  return summarize(points.map((p) => ({ ts: p.ts, mean: isGap(p) ? null : p.mean, max: p.max })));
}

/** Completitud del rango: lecturas válidas sobre esperadas; nula si el servidor no las informa. */
export function completeness(points: OccupancyPoint[]): number | null {
  let validas = 0;
  let esperadas = 0;
  for (const p of points) {
    if (p.n_expected === undefined) continue;
    validas += p.n_valid ?? 0;
    esperadas += p.n_expected;
  }
  return esperadas > 0 ? validas / esperadas : null;
}
