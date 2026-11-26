// Resumen de una serie (mín, promedio, máx) sin contar huecos (FE-42, INV-03): un punto sin valor es un hueco, nunca un cero.
// Importado de las utilidades de series del prototipo y adaptado a los puntos del contrato (`mean`, `min`, `max`, `n`).
export interface PointLike {
  ts: string;
  mean: number | null;
  min?: number | null;
  max?: number | null;
}

export interface SeriesSummary {
  min: number | null;
  max: number | null;
  mean: number | null;
  /** Puntos sin valor dentro de la serie. */
  gaps: number;
  n: number;
}

export function summarize(points: readonly PointLike[]): SeriesSummary {
  let min: number | null = null;
  let max: number | null = null;
  let sum = 0;
  let n = 0;
  for (const p of points) {
    if (p.mean === null) continue;
    n += 1;
    sum += p.mean;
    const lo = p.min ?? p.mean;
    const hi = p.max ?? p.mean;
    if (min === null || lo < min) min = lo;
    if (max === null || hi > max) max = hi;
  }
  return { min, max, mean: n > 0 ? sum / n : null, gaps: points.length - n, n };
}
