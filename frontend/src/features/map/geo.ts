// Geometría del polígono del espacio (FE-104, DLT-035): funciones puras en [lon, lat] como el GeoJSON del contrato.
// Adaptado de la biblioteca del polígono del MVP: validación previa a la del servidor y operaciones del editor.
export type LonLat = [number, number];

export const MIN_VERTICES = 3;
export const MAX_VERTICES = 50;
/** Tolerancia del nodo fuera del polígono que acepta el servidor (DLT-037). */
export const NEAR_METERS = 50;
const M_PER_DEG = 111_320;

export interface GeoPolygon {
  type: "Polygon";
  coordinates: number[][][];
}

/** Anillo abierto (sin repetir el primer vértice) a partir del GeoJSON del espacio; vacío si no hay polígono válido. */
export function ringOf(geojson: unknown): LonLat[] {
  const g = geojson as Partial<GeoPolygon> | null | undefined;
  const anillo = g?.type === "Polygon" ? g.coordinates?.[0] : undefined;
  if (!Array.isArray(anillo)) return [];
  const puntos = anillo
    .filter((p) => Array.isArray(p) && Number.isFinite(p[0]) && Number.isFinite(p[1]))
    .map((p) => [p[0], p[1]] as LonLat);
  const [a, z] = [puntos[0], puntos.at(-1)];
  if (puntos.length > 1 && a && z && a[0] === z[0] && a[1] === z[1]) puntos.pop();
  return puntos;
}

export const round6 = (n: number) => Math.round(n * 1e6) / 1e6;

/** GeoJSON cerrado para el contrato (6 decimales: unos 10 cm). */
export function toGeojson(ring: readonly LonLat[]): GeoPolygon {
  const r = ring.map(([lon, lat]) => [round6(lon), round6(lat)]);
  return { type: "Polygon", coordinates: [[...r, r[0]]] };
}

export function centroid(ring: readonly LonLat[]): LonLat | null {
  if (ring.length === 0) return null;
  const lon = ring.reduce((s, p) => s + p[0], 0) / ring.length;
  const lat = ring.reduce((s, p) => s + p[1], 0) / ring.length;
  return [lon, lat];
}

/** Metros locales (equirectangular): sirve para espacios de decenas a cientos de metros. */
function toMeters(p: LonLat, o: LonLat): [number, number] {
  const kLon = M_PER_DEG * Math.cos((o[1] * Math.PI) / 180);
  return [(p[0] - o[0]) * kLon, (p[1] - o[1]) * M_PER_DEG];
}

export function areaM2(ring: readonly LonLat[]): number {
  if (ring.length < 3) return 0;
  const pts = ring.map((p) => toMeters(p, ring[0]));
  let s = 0;
  pts.forEach(([x1, y1], i) => {
    const [x2, y2] = pts[(i + 1) % pts.length];
    s += x1 * y2 - x2 * y1;
  });
  return Math.abs(s) / 2;
}

const cruz = (ax: number, ay: number, bx: number, by: number) => ax * by - ay * bx;

function seCruzan(a: number[], b: number[], c: number[], d: number[]): boolean {
  const d1 = cruz(b[0] - a[0], b[1] - a[1], c[0] - a[0], c[1] - a[1]);
  const d2 = cruz(b[0] - a[0], b[1] - a[1], d[0] - a[0], d[1] - a[1]);
  const d3 = cruz(d[0] - c[0], d[1] - c[1], a[0] - c[0], a[1] - c[1]);
  const d4 = cruz(d[0] - c[0], d[1] - c[1], b[0] - c[0], b[1] - c[1]);
  return d1 * d2 < 0 && d3 * d4 < 0;
}

/** Verdadero si dos aristas no contiguas se cruzan (el servidor responde 422, DLT-035). */
export function selfIntersects(ring: readonly LonLat[]): boolean {
  const n = ring.length;
  if (n < 4) return false;
  const pts = ring.map((p) => toMeters(p, ring[0]));
  for (let i = 0; i < n; i++) {
    for (let j = i + 1; j < n; j++) {
      if ((j + 1) % n === i || (i + 1) % n === j) continue;
      if (seCruzan(pts[i], pts[(i + 1) % n], pts[j], pts[(j + 1) % n])) return true;
    }
  }
  return false;
}

export function pointInPolygon(p: LonLat, ring: readonly LonLat[]): boolean {
  let dentro = false;
  for (let i = 0, j = ring.length - 1; i < ring.length; j = i++) {
    const [xi, yi] = ring[i];
    const [xj, yj] = ring[j];
    if (yi > p[1] !== yj > p[1] && p[0] < ((xj - xi) * (p[1] - yi)) / (yj - yi) + xi) dentro = !dentro;
  }
  return dentro;
}

/** Distancia en metros del punto al borde del polígono (0 si está dentro). */
export function distanceToPolygonM(p: LonLat, ring: readonly LonLat[]): number {
  if (ring.length < 3 || pointInPolygon(p, ring)) return 0;
  const [px, py] = toMeters(p, ring[0]);
  const pts = ring.map((q) => toMeters(q, ring[0]));
  let min = Infinity;
  pts.forEach(([ax, ay], i) => {
    const [bx, by] = pts[(i + 1) % pts.length];
    const largo = (bx - ax) ** 2 + (by - ay) ** 2;
    const u = largo === 0 ? 0 : Math.max(0, Math.min(1, ((px - ax) * (bx - ax) + (py - ay) * (by - ay)) / largo));
    min = Math.min(min, Math.hypot(px - (ax + u * (bx - ax)), py - (ay + u * (by - ay))));
  });
  return min;
}

export type RingProblem = "tooFew" | "tooMany" | "range" | "repeated" | "noArea" | "crossing";

/** Primer problema que impediría guardar el polígono, o null. */
export function ringProblem(ring: readonly LonLat[]): RingProblem | null {
  if (ring.length < MIN_VERTICES) return "tooFew";
  if (ring.length > MAX_VERTICES) return "tooMany";
  if (ring.some(([lon, lat]) => !(Math.abs(lat) <= 90 && Math.abs(lon) <= 180))) return "range";
  if (new Set(ring.map(([lon, lat]) => `${round6(lon)},${round6(lat)}`)).size !== ring.length) return "repeated";
  if (selfIntersects(ring)) return "crossing";
  if (areaM2(ring) < 1) return "noArea";
  return null;
}

export const moveVertex = (ring: readonly LonLat[], i: number, to: LonLat): LonLat[] =>
  ring.map((p, k) => (k === i ? to : p));

/** Inserta un vértice en el punto medio de la arista que sale de `i`. */
export function insertAfter(ring: readonly LonLat[], i: number): LonLat[] {
  if (ring.length >= MAX_VERTICES || i < 0 || i >= ring.length) return [...ring];
  const [a, b] = [ring[i], ring[(i + 1) % ring.length]];
  const out = [...ring];
  out.splice(i + 1, 0, [(a[0] + b[0]) / 2, (a[1] + b[1]) / 2]);
  return out;
}

export function removeVertex(ring: readonly LonLat[], i: number): LonLat[] {
  if (ring.length <= MIN_VERTICES) return [...ring];
  return ring.filter((_, k) => k !== i);
}

/** Desplaza un punto en metros hacia el norte y el este (edición con teclado). */
export function nudge([lon, lat]: LonLat, northM: number, eastM: number): LonLat {
  const kLon = M_PER_DEG * Math.cos((lat * Math.PI) / 180);
  return [lon + eastM / kLon, lat + northM / M_PER_DEG];
}

/** Cuadrado de `ladoM` metros alrededor de un centro: punto de partida para dibujar un polígono nuevo. */
export function squareAround(c: LonLat, ladoM = 40): LonLat[] {
  const h = ladoM / 2;
  return [nudge(c, h, -h), nudge(c, h, h), nudge(c, -h, h), nudge(c, -h, -h)];
}

/** Enlace de Google Maps al centro del polígono (FE-106). */
export function googleMapsUrl(c: LonLat): string {
  return `https://www.google.com/maps/search/?api=1&query=${c[1].toFixed(6)},${c[0].toFixed(6)}`;
}

/** Proyección Web Mercator a píxeles de mundo (256 × 2^z). */
export function project([lon, lat]: LonLat, z: number): [number, number] {
  const escala = 256 * 2 ** z;
  const s = Math.sin((Math.max(-85, Math.min(85, lat)) * Math.PI) / 180);
  return [((lon + 180) / 360) * escala, (0.5 - Math.log((1 + s) / (1 - s)) / (4 * Math.PI)) * escala];
}

export function unproject([x, y]: [number, number], z: number): LonLat {
  const escala = 256 * 2 ** z;
  const n = Math.PI - (2 * Math.PI * y) / escala;
  return [(x / escala) * 360 - 180, (180 / Math.PI) * Math.atan(Math.sinh(n))];
}

/** Zoom fraccionario que encaja todos los puntos en `ancho × alto` con un margen. */
export function fitZoom(points: readonly LonLat[], ancho: number, alto: number, margen = 32): number {
  if (points.length === 0) return 3;
  const pts = points.map((p) => project(p, 0));
  const dx = Math.max(Math.max(...pts.map((p) => p[0])) - Math.min(...pts.map((p) => p[0])), 1e-9);
  const dy = Math.max(Math.max(...pts.map((p) => p[1])) - Math.min(...pts.map((p) => p[1])), 1e-9);
  const z = Math.log2(Math.min(Math.max(ancho - 2 * margen, 1) / dx, Math.max(alto - 2 * margen, 1) / dy));
  return Math.max(2, Math.min(20, z));
}
