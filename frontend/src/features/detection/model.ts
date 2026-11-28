// Reglas puras de la vista de detección: motivos de la lista cerrada, errores de la vista instantánea, cuota, campos del
// bloque de conteo con los rangos de vision-config v1, zonas del editor y resúmenes de calidad (SPEC-024 R2, R6, R12–R14).
import type { CampaignCreate, CountQuality, SnapshotQuota, SnapshotReason } from "./api";
import { DetectionError } from "./api";
import { polygonIssue, ZONE_NAME, MAX_ZONES, type PolygonIssue, type Px } from "./polygon";
import type { DKey } from "./text";

/** Vida de la imagen en el navegador (R9). */
export const VIEW_SECONDS = 60;

/** Motivos de la vista instantánea; la configuración de zonas va aparte y solo para administración (R7). */
export const VIEW_REASONS: readonly { value: Exclude<SnapshotReason, "zone_setup">; key: DKey }[] = [
  { value: "verify_occupancy", key: "detection.reason.occupancy" },
  { value: "verify_incident", key: "detection.reason.incident" },
  { value: "maintenance", key: "detection.reason.maintenance" },
];

/** Mensaje claro de un rechazo al pedir la imagen (R4–R7). */
export function snapshotError(e: unknown): { key: DKey; min?: number } {
  const status = e instanceof DetectionError ? e.status : 0;
  if (status === 409) return { key: "detection.err.notOperational" };
  if (status === 429) {
    const espera = e instanceof DetectionError ? e.retryAfterS : null;
    return espera
      ? { key: "detection.err.quota", min: Math.max(1, Math.ceil(espera / 60)) }
      : { key: "detection.err.quotaNow" };
  }
  if (status === 504) return { key: "detection.err.noReply" };
  if (status === 403 || status === 404) return { key: "detection.err.forbidden" };
  return { key: "detection.err.generic" };
}

/** Código estable del problema RFC 9457 (`code`), si el servidor lo envía. */
export function problemCode(e: unknown): string | undefined {
  const p = e && typeof e === "object" && "problem" in e ? (e as { problem?: { code?: unknown } }).problem : undefined;
  return typeof p?.code === "string" ? p.code : undefined;
}

/** Códigos de 409 con mensaje propio (contrato 1.13.0; ADR-0024 P1 y P2). */
const CONFLICT_KEYS: Readonly<Record<string, DKey>> = {
  zones_not_published: "detection.err.zonesNotPublished",
  agent_params_schema_unavailable: "detection.err.paramsUnavailable",
};

/** Mensaje de un 409 por su código; sin código conocido usa el de la acción. */
export function conflictKey(e: unknown, fallback: DKey): DKey {
  const code = problemCode(e);
  return (code && Object.hasOwn(CONFLICT_KEYS, code) ? CONFLICT_KEYS[code] : undefined) ?? fallback;
}

export const quotaLeft = (q: SnapshotQuota) => ({
  hour: Math.max(0, q.hour_limit - q.hour_used),
  day: Math.max(0, q.day_limit - q.day_used),
});
export const quotaExhausted = (q: SnapshotQuota) => {
  const r = quotaLeft(q);
  return r.hour === 0 || r.day === 0;
};

export type FieldKind = "bool" | "int" | "number" | "size" | "window";
export interface VisionField {
  path: string;
  key: DKey;
  kind: FieldKind;
  group: "count" | "detect" | "view";
  min?: number;
  max?: number;
  step?: number;
  fallback: number | boolean | string;
}

/** Rangos de vision-config v1; el servidor aplica además los del programa del nodo y responde con el puntero del campo. */
export const VISION_FIELDS: readonly VisionField[] = [
  { path: "vision.enabled", key: "detection.field.enabled", kind: "bool", group: "count", fallback: false },
  { path: "vision.every_s", key: "detection.field.every", kind: "int", group: "count", min: 5, max: 900, fallback: 60 },
  { path: "schedule.active", key: "detection.field.active", kind: "window", group: "count", fallback: "07:00-22:00" },
  {
    path: "vision.smoothing_window",
    key: "detection.field.smoothing",
    kind: "int",
    group: "count",
    min: 1,
    max: 10,
    fallback: 3,
  },
  {
    path: "vision.min_confidence",
    key: "detection.field.confidence",
    kind: "number",
    group: "detect",
    min: 0.05,
    max: 0.95,
    step: 0.05,
    fallback: 0.35,
  },
  {
    path: "vision.nms_iou",
    key: "detection.field.overlap",
    kind: "number",
    group: "detect",
    min: 0.1,
    max: 0.9,
    step: 0.05,
    fallback: 0.45,
  },
  { path: "vision.input_size", key: "detection.field.inputSize", kind: "size", group: "detect", fallback: 320 },
  {
    path: "vision.min_box_px",
    key: "detection.field.minBox",
    kind: "int",
    group: "detect",
    min: 4,
    max: 200,
    fallback: 12,
  },
  {
    path: "vision.max_detections",
    key: "detection.field.maxDetections",
    kind: "int",
    group: "detect",
    min: 1,
    max: 300,
    fallback: 150,
  },
  {
    path: "vision.light_min_lux_proxy",
    key: "detection.field.light",
    kind: "number",
    group: "detect",
    min: 0,
    max: 255,
    step: 1,
    fallback: 40,
  },
  {
    path: "vision.snapshot.blur_sigma",
    key: "detection.field.blur",
    kind: "number",
    group: "view",
    min: 2,
    max: 20,
    step: 1,
    fallback: 8,
  },
  {
    path: "vision.snapshot.box_padding_px",
    key: "detection.field.padding",
    kind: "int",
    group: "view",
    min: 0,
    max: 32,
    fallback: 6,
  },
  {
    path: "vision.snapshot.jpeg_quality",
    key: "detection.field.jpeg",
    kind: "int",
    group: "view",
    min: 30,
    max: 85,
    fallback: 60,
  },
];
export const INPUT_SIZES = [320, 416, 640] as const;
const WINDOW = /^([01][0-9]|2[0-3]):[0-5][0-9]-([01][0-9]|2[0-4]):[0-5][0-9]$/;

/** Error de un campo con su texto crudo, o null si es válido. */
export function fieldError(f: VisionField, raw: string | boolean): { key: DKey; min?: number; max?: number } | null {
  if (f.kind === "bool" || f.kind === "size") return null;
  if (f.kind === "window") return WINDOW.test(String(raw)) ? null : { key: "detection.field.activeErr" };
  const n = Number(String(raw).replace(",", "."));
  if (String(raw).trim() === "" || !Number.isFinite(n)) return { key: "detection.field.number" };
  if (f.kind === "int" && !Number.isInteger(n)) return { key: "detection.field.integer" };
  if ((f.min !== undefined && n < f.min) || (f.max !== undefined && n > f.max))
    return { key: "detection.params.range", min: f.min, max: f.max };
  return null;
}

export const parseField = (f: VisionField, raw: string | boolean): unknown =>
  f.kind === "bool" ? raw === true : f.kind === "window" ? String(raw) : Number(String(raw).replace(",", "."));

/** «/vision/every_s» → «vision.every_s», para ubicar el error del servidor en su campo. */
export const pointerPath = (pointer: string) => pointer.replace(/^\//, "").split("/").join(".");

export function getPath(doc: Record<string, unknown>, path: string): unknown {
  return path
    .split(".")
    .reduce<unknown>((o, k) => (o && typeof o === "object" ? (o as Record<string, unknown>)[k] : undefined), doc);
}

export function setPath(doc: Record<string, unknown>, path: string, value: unknown): Record<string, unknown> {
  const [cabeza, ...resto] = path.split(".");
  if (!cabeza) return doc;
  if (resto.length === 0) return { ...doc, [cabeza]: value };
  const hijo = doc[cabeza];
  const base = hijo && typeof hijo === "object" ? (hijo as Record<string, unknown>) : {};
  return { ...doc, [cabeza]: setPath(base, resto.join("."), value) };
}

export interface ZoneDraft {
  key: string;
  name: string;
  active: boolean;
  points: Px[];
}
export type ZoneProblem = PolygonIssue | "name" | "dup";

/** Problemas por zona del borrador; el conjunto se publica solo sin ninguno. */
export function zoneProblems(zones: readonly ZoneDraft[]): (ZoneProblem | null)[] {
  return zones.map((z, i) => {
    if (!ZONE_NAME.test(z.name)) return "name";
    if (zones.findIndex((o) => o.name === z.name) !== i) return "dup";
    return polygonIssue(z.points);
  });
}
export const canAddZone = (zones: readonly ZoneDraft[]) => zones.length < MAX_ZONES;

export const PROBLEM_KEY: Record<ZoneProblem, DKey> = {
  min: "detection.poly.min",
  max: "detection.poly.max",
  cross: "detection.poly.cross",
  area: "detection.poly.area",
  name: "detection.poly.name",
  dup: "detection.poly.dup",
};

/** Conteo manual: entero de 0 a 500 por zona (ManualCount). */
export function parseManual(raw: Record<string, string>): Record<string, number> | null {
  const salida: Record<string, number> = {};
  for (const [zona, v] of Object.entries(raw)) {
    const n = Number(v);
    if (v.trim() === "" || !Number.isInteger(n) || n < 0 || n > 500) return null;
    salida[zona] = n;
  }
  return Object.keys(salida).length > 0 ? salida : null;
}

export const QUALITY_FLAGS = [
  ["ok", "detection.flag.ok"],
  ["low_confidence", "detection.flag.lowConfidence"],
  ["degraded_light", "detection.flag.degradedLight"],
  ["skipped", "detection.flag.skipped"],
  ["fallback", "detection.flag.fallback"],
  ["error", "detection.flag.error"],
  ["missing", "detection.flag.missing"],
] as const satisfies readonly (readonly [keyof CountQuality["ratios"], DKey])[];

/** Medias del periodo sin contar los días sin dato como cero (R14). */
export function qualitySummary(items: readonly CountQuality[]) {
  const conf = items.map((d) => d.mean_confidence).filter((v): v is number => v !== null);
  return {
    ok: items.length ? items.reduce((s, d) => s + d.ratios.ok, 0) / items.length : null,
    confidence: conf.length ? conf.reduce((s, v) => s + v, 0) / conf.length : null,
    driftDays: items.filter((d) => d.drift_suspected).length,
  };
}

/** Porcentaje con una cifra decimal; null es «sin dato», nunca cero (R14). */
export const pct = (v: number | null | undefined): string | null =>
  v === null || v === undefined ? null : (Math.round(v * 1000) / 10).toLocaleString("es-PE");
export const num = (v: number | null | undefined, digits = 1): string | null =>
  v === null || v === undefined ? null : v.toLocaleString("es-PE", { maximumFractionDigits: digits });

export interface CampaignForm {
  nodeId: string;
  name: string;
  every: string;
  sessions: { start: string; min: string }[];
}

/** Cuerpo de la campaña si el formulario es válido: nombre, intervalo 5–60 s y sesiones futuras de 1 a 60 min (SPEC-024 §2.1 D). */
export function campaignForm(f: CampaignForm, now: number): CampaignCreate | null {
  const every = Number(f.every);
  const nombre = f.name.trim();
  if (!nombre || nombre.length > 80 || !Number.isInteger(every) || every < 5 || every > 60) return null;
  if (f.sessions.length < 1 || f.sessions.length > 30) return null;
  const sesiones: CampaignCreate["sessions"] = [];
  for (const s of f.sessions) {
    const inicio = new Date(s.start).getTime();
    const min = Number(s.min);
    if (!Number.isFinite(inicio) || inicio <= now || !Number.isInteger(min) || min < 1 || min > 60) return null;
    sesiones.push({ starts_at: new Date(inicio).toISOString(), duration_s: min * 60 });
  }
  return { node_id: f.nodeId, name: nombre, every_s: every, sessions: sesiones };
}
