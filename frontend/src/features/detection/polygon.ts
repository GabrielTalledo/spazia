// Geometría de las zonas de conteo en píxeles de la imagen (funciones puras): validación (3 a 32 puntos, sin
// autointersección, con área) y operaciones del editor que devuelven un arreglo nuevo (SPEC-024 R1, ZoneSetCreate).
// Base: features/mapa/lib/polygon.ts del MVP (DLT-029), pasado de latitud y longitud a píxeles enteros y sin textos.
export type Px = [number, number];

export const MIN_POINTS = 3;
export const MAX_POINTS = 32;
export const MAX_ZONES = 20;
export const ZONE_NAME = /^[a-z0-9_-]{1,40}$/;

export type PolygonIssue = "min" | "max" | "cross" | "area";

/** Área por la fórmula del cordón, en píxeles cuadrados. */
export function areaPx(poly: readonly Px[]): number {
  if (poly.length < 3) return 0;
  let s = 0;
  for (let i = 0; i < poly.length; i++) {
    const [x1, y1] = poly[i]!;
    const [x2, y2] = poly[(i + 1) % poly.length]!;
    s += x1 * y2 - x2 * y1;
  }
  return Math.abs(s) / 2;
}

const cross = (ax: number, ay: number, bx: number, by: number) => ax * by - ay * bx;

/** Intersección propia (no solo en extremos compartidos) de los segmentos ab y cd. */
function segmentsCross(a: Px, b: Px, c: Px, d: Px): boolean {
  const d1 = cross(b[0] - a[0], b[1] - a[1], c[0] - a[0], c[1] - a[1]);
  const d2 = cross(b[0] - a[0], b[1] - a[1], d[0] - a[0], d[1] - a[1]);
  const d3 = cross(d[0] - c[0], d[1] - c[1], a[0] - c[0], a[1] - c[1]);
  const d4 = cross(d[0] - c[0], d[1] - c[1], b[0] - c[0], b[1] - c[1]);
  return d1 * d2 < 0 && d3 * d4 < 0;
}

export function selfIntersects(poly: readonly Px[]): boolean {
  const n = poly.length;
  if (n < 4) return false;
  for (let i = 0; i < n; i++) {
    for (let j = i + 1; j < n; j++) {
      // Las aristas contiguas comparten un punto: no se comparan.
      if ((j + 1) % n === i || (i + 1) % n === j) continue;
      if (segmentsCross(poly[i]!, poly[(i + 1) % n]!, poly[j]!, poly[(j + 1) % n]!)) return true;
    }
  }
  return false;
}

/** Primer problema del polígono o null si es publicable. */
export function polygonIssue(poly: readonly Px[]): PolygonIssue | null {
  if (poly.length < MIN_POINTS) return "min";
  if (poly.length > MAX_POINTS) return "max";
  if (selfIntersects(poly)) return "cross";
  if (areaPx(poly) < 1) return "area";
  return null;
}

/** Ajusta un punto al lienzo y a píxeles enteros. */
export function clampPx(p: Px, width: number, height: number): Px {
  const lim = (v: number, max: number) => Math.min(Math.max(Math.round(v), 0), max);
  return [lim(p[0], width), lim(p[1], height)];
}

export function addPoint(poly: readonly Px[], p: Px): Px[] {
  return poly.length >= MAX_POINTS ? [...poly] : [...poly, p];
}

export function movePoint(poly: readonly Px[], index: number, to: Px): Px[] {
  if (index < 0 || index >= poly.length) return [...poly];
  return poly.map((p, i) => (i === index ? to : p));
}

export function removePoint(poly: readonly Px[], index: number): Px[] {
  return poly.filter((_, i) => i !== index);
}

/** Lleva un polígono a otra escala de imagen (p. ej., de 320 px al ancho de la imagen tomada). */
export function rescale(poly: readonly Px[], from: number, to: number): Px[] {
  if (from <= 0 || from === to) return poly.map((p) => [p[0], p[1]]);
  const k = to / from;
  return poly.map(([x, y]) => [Math.round(x * k), Math.round(y * k)]);
}

export const toPx = (p: readonly number[]): Px => [p[0] ?? 0, p[1] ?? 0];
