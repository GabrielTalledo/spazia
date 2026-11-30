// Reglas puras de la vista de estadísticas: periodo en la URL, resolución automática (RNF-05: ≤ 500 puntos), último valor
// por indicador (ausente es «sin dato», INV-03), semáforo de metas (FE-86), validación de umbrales y matriz día × hora (FE-76).
import type { Key } from "../../i18n";
import { formatDateTime, formatNumber } from "../../routes/panel/lib/format";
import type { GoalDirection, Granularity, IndicatorGoalStatus, IndicatorValue, PatternCell, Range } from "./api";
import { formatHourOfDay } from "../../lib/datetime";

export const RANGES = ["24h", "7d", "30d", "90d"] as const;
export type RangeKey = (typeof RANGES)[number] | "custom";
const HORA = 3_600_000;
const DIA = 24 * HORA;
const SPAN: Record<(typeof RANGES)[number], number> = { "24h": DIA, "7d": 7 * DIA, "30d": 30 * DIA, "90d": 90 * DIA };
const DATE_RE = /^\d{4}-\d{2}-\d{2}$/;

/** Inicio del día local de una fecha AAAA-MM-DD. */
const localDay = (fecha: string) => {
  const [a, m, d] = fecha.split("-").map(Number);
  return new Date(a, m - 1, d).getTime();
};

/** Periodo pedido en la URL (`range` o `from`/`to` como fechas); por defecto, los últimos 7 días. */
export function resolveRange(params: URLSearchParams, ahora: number): Range & { key: RangeKey } {
  const desde = params.get("from");
  const hasta = params.get("to");
  if (desde && hasta && DATE_RE.test(desde) && DATE_RE.test(hasta) && localDay(hasta) >= localDay(desde)) {
    return {
      key: "custom",
      from: new Date(localDay(desde)).toISOString(),
      to: new Date(localDay(hasta) + DIA).toISOString(),
    };
  }
  const pedido = params.get("range");
  const key = (RANGES as readonly string[]).includes(pedido ?? "") ? (pedido as (typeof RANGES)[number]) : "7d";
  const fin = Math.ceil(ahora / 60_000) * 60_000;
  return { key, from: new Date(fin - SPAN[key]).toISOString(), to: new Date(fin).toISOString() };
}

/** Resolución automática: minuto hasta 48 h, hora hasta 31 días, día en adelante (no más de ~750 puntos). */
export function autoGranularity(r: Range): Granularity {
  const ms = Date.parse(r.to) - Date.parse(r.from);
  if (ms <= 48 * HORA) return "minute";
  if (ms <= 31 * DIA) return "hour";
  return "day";
}

const GRAN: Record<string, Key> = {
  minute: "stats.gran.minute",
  hour: "stats.gran.hour",
  day: "stats.gran.day",
  week: "stats.gran.week",
  month: "stats.gran.month",
};
/** Clave del catálogo para una resolución conocida; `null` si el servidor ya envía texto legible. */
export const granularityKey = (g: string): Key | null => GRAN[g] ?? null;

/** Valores de un indicador ordenados por día. */
export const seriesOf = (values: IndicatorValue[], code: string) =>
  values.filter((v) => v.indicator_code === code).sort((a, b) => a.day.localeCompare(b.day));

/** Último día con valor; `null` si en el periodo no hay ninguno (nunca se muestra como cero). */
export function lastValue(values: IndicatorValue[], code: string): IndicatorValue | null {
  const serie = seriesOf(values, code);
  for (let i = serie.length - 1; i >= 0; i--) if (serie[i].value !== null) return serie[i];
  return null;
}

/** Completitud media del periodo como fracción; `null` sin días. */
export function meanCompleteness(values: IndicatorValue[], code: string): number | null {
  const serie = seriesOf(values, code);
  if (serie.length === 0) return null;
  return serie.reduce((s, v) => s + v.completeness, 0) / serie.length;
}

export const percent = (fraccion: number, digitos = 1) => `${formatNumber(fraccion * 100, digitos)} %`;

/** Cifra con su unidad; «%» va pegado al número con espacio fino de la convención es-PE. */
export function formatValue(valor: number | null, unidad: string | null, digitos = 2): string | null {
  if (valor === null || !Number.isFinite(valor)) return null;
  const n = formatNumber(valor, digitos);
  return unidad ? `${n} ${unidad}` : n;
}

export type Light = IndicatorGoalStatus["light"];
export const LIGHT_TONE: Record<Light, "ok" | "warn" | "critical" | "nodata"> = {
  green: "ok",
  amber: "warn",
  red: "critical",
  none: "nodata",
};
export const LIGHT_KEY: Record<Light, Key> = {
  green: "stats.goal.light.green",
  amber: "stats.goal.light.amber",
  red: "stats.goal.light.red",
  none: "stats.goal.light.none",
};

/** Validación de umbrales (base: validateTarget del MVP): el orden depende del sentido de la meta. */
export function validateGoal(g: { direction: GoalDirection; warn_value: number; alert_value: number }): Key | null {
  if (!Number.isFinite(g.warn_value) || !Number.isFinite(g.alert_value)) return "stats.goal.notNumber";
  if (g.direction === "lower_is_better" && g.warn_value > g.alert_value) return "stats.goal.lowerOrder";
  if (g.direction === "higher_is_better" && g.warn_value < g.alert_value) return "stats.goal.higherOrder";
  return null;
}

/** Semáforo calculado en el cliente para previsualizar una meta antes de guardarla (el servidor es la fuente). */
export function previewLight(
  valor: number | null,
  g: { direction: GoalDirection; warn_value: number; alert_value: number },
): Light {
  if (valor === null) return "none";
  const peor = g.direction === "lower_is_better" ? (a: number, b: number) => a >= b : (a: number, b: number) => a <= b;
  if (peor(valor, g.alert_value)) return "red";
  if (peor(valor, g.warn_value)) return "amber";
  return "green";
}

export interface HeatMatrix {
  hours: number[];
  rows: (number | null)[][];
  min: number;
  max: number;
  peak: { weekday: number; hour: number; value: number } | null;
}

/** Matriz lunes a domingo × hora con la mediana; horas visibles = rango con datos (7 a 21 si no hay ninguno). */
export function heatMatrix(cells: PatternCell[]): HeatMatrix {
  const rows: (number | null)[][] = Array.from({ length: 7 }, () => Array<number | null>(24).fill(null));
  let min = Infinity;
  let max = -Infinity;
  let peak: HeatMatrix["peak"] = null;
  let lo = 24;
  let hi = -1;
  for (const c of cells) {
    if (c.weekday === undefined || c.hour === undefined || c.p50 === null || c.weekday < 1 || c.weekday > 7) continue;
    rows[c.weekday - 1][c.hour] = c.p50;
    min = Math.min(min, c.p50);
    max = Math.max(max, c.p50);
    lo = Math.min(lo, c.hour);
    hi = Math.max(hi, c.hour);
    if (!peak || c.p50 > peak.value) peak = { weekday: c.weekday, hour: c.hour, value: c.p50 };
  }
  const hours =
    hi < 0 ? Array.from({ length: 15 }, (_, i) => 7 + i) : Array.from({ length: hi - lo + 1 }, (_, i) => lo + i);
  return { hours, rows, min: hi < 0 ? 0 : min, max: hi < 0 ? 0 : max, peak };
}

/** Intensidad 0..1 de una celda dentro de la escala; una escala plana pinta todo a media intensidad. */
export const intensity = (v: number, min: number, max: number) => (max === min ? 0.5 : (v - min) / (max - min));

/** Duración legible de un hueco. */
export function formatDuration(desde: string, hasta: string): string {
  const min = Math.max(0, Math.round((Date.parse(hasta) - Date.parse(desde)) / 60_000));
  if (min < 60) return `${min} min`;
  const h = Math.floor(min / 60);
  return min % 60 ? `${h} h ${min % 60} min` : `${h} h`;
}

/** Huecos ordenados de mayor a menor duración. */
export const longestGaps = <T extends { from: string; to: string }>(gaps: T[], n = 5) =>
  [...gaps].sort((a, b) => Date.parse(b.to) - Date.parse(b.from) - (Date.parse(a.to) - Date.parse(a.from))).slice(0, n);

const ESTADOS: Record<string, Key> = {
  confirmed: "stats.res.state.confirmed",
  cancelled: "stats.res.state.cancelled",
  no_show: "stats.res.state.noShow",
  released: "stats.res.state.released",
  completed: "stats.res.state.completed",
  ongoing: "stats.res.state.ongoing",
};
export const stateKey = (estado: string): Key => ESTADOS[estado] ?? "stats.res.state.other";

/** Hora del día «07:00». */
export const hourLabel = (h: number) => formatHourOfDay(h);

/** Fecha y hora legibles de un instante ISO. */
export const formatWhen = (iso: string) => formatDateTime(Date.parse(iso) / 1000);
