// Cálculos puros del análisis sobre la respuesta del núcleo: periodos, hora local, suficiencia, perfil de 24 horas,
// punto de rocío, relaciones y ocupación por día y hora (CAMBIO-022, DPR-137). Lo que falta no cuenta como cero.
import { addDays } from "../../bookings/model";
import { CONDITION_VARIABLE, type Condition, type Day, type Point, type SpaceAnalysis } from "./types";

export const MAX_DAYS = 31;
/** Un día es suficiente con al menos el 70 % de sus minutos esperados. */
export const SUFFICIENT_SHARE = 0.7;
export const MIN_TREND_DAYS = 7;
export const MIN_PAIRS = 30;
export const MIN_WEEKS = 3;
/** Horas con sol para no llamar «UV bajo» a la noche. */
export const isDaylight = (hour: number) => hour >= 6 && hour < 18;

export interface Range {
  from: string;
  to: string;
}

export const length = ({ from, to }: Range) => Math.round((Date.parse(to) - Date.parse(from)) / 86_400_000) + 1;
export const lastDays = (n: number, today: string): Range => ({ from: addDays(today, 1 - n), to: today });
export const previousRange = (r: Range): Range => ({ from: addDays(r.from, -length(r)), to: addDays(r.from, -1) });
export function rangeError(r: Range): "order" | "long" | "missing" | null {
  if (!r.from || !r.to) return "missing";
  if (r.from > r.to) return "order";
  return length(r) > MAX_DAYS ? "long" : null;
}

const formats = new Map<string, Intl.DateTimeFormat>();
export interface LocalParts {
  date: string;
  hour: number;
  /** 0 = lunes. */
  dow: number;
}
export function localParts(ts: string, tz: string): LocalParts {
  let f = formats.get(tz);
  if (!f) {
    const options = { year: "numeric", month: "2-digit", day: "2-digit", hour: "2-digit", hourCycle: "h23" } as const;
    f = new Intl.DateTimeFormat("en-CA", { timeZone: tz, ...options });
    formats.set(tz, f);
  }
  const p = Object.fromEntries(f.formatToParts(new Date(ts)).map((x) => [x.type, x.value]));
  const date = `${p.year}-${p.month}-${p.day}`;
  return { date, hour: Number(p.hour), dow: dowOf(date) };
}
export const dowOf = (date: string) => (new Date(`${date}T00:00:00Z`).getUTCDay() + 6) % 7;

export const has = (a: SpaceAnalysis, variable: string) => a.variables.some((v) => v.code === variable);
export const unitOf = (a: SpaceAnalysis, variable: string) => {
  const unit = a.variables.find((v) => v.code === variable)?.unit;
  return !unit || unit === "people" || unit === "UV" ? "" : unit;
};
export const pointsOf = (a: SpaceAnalysis, variable: string) =>
  a.series.find((s) => s.variable === variable)?.points ?? [];
export const daysOf = (a: SpaceAnalysis, variable: string) => a.days.filter((d) => d.variable === variable);
export const thresholdOf = (a: SpaceAnalysis, key: string) => a.thresholds.find((x) => x.key === key);

export const isSufficient = (d: Day) =>
  d.expected_minutes > 0 && d.covered_minutes / d.expected_minutes >= SUFFICIENT_SHARE;

/** Cobertura del periodo por variable, de 0 a 1; `null` si no se esperaba ningún minuto. */
export function coverage(a: SpaceAnalysis, variable: string): number | null {
  const days = daysOf(a, variable);
  const expected = days.reduce((s, d) => s + d.expected_minutes, 0);
  if (!expected) return null;
  return Math.min(1, days.reduce((s, d) => s + d.covered_minutes, 0) / expected);
}

export function percentile(sorted: number[], q: number): number {
  const at = (sorted.length - 1) * q;
  const low = Math.floor(at);
  const high = Math.ceil(at);
  return sorted[low]! + (sorted[high]! - sorted[low]!) * (at - low);
}
export const average = (xs: number[]) => (xs.length ? xs.reduce((s, x) => s + x, 0) / xs.length : null);

export interface HourStat {
  hour: number;
  n: number;
  p10: number | null;
  p50: number | null;
  p90: number | null;
}

/** Perfil de 24 horas a partir de las medias horarias; una hora sin datos queda como hueco. */
export function profile(points: Point[], tz: string, keep: (p: LocalParts) => boolean = () => true): HourStat[] {
  const bins: number[][] = Array.from({ length: 24 }, () => []);
  for (const point of points) {
    const local = localParts(point.ts, tz);
    if (point.mean !== null && keep(local)) bins[local.hour]!.push(point.mean);
  }
  return bins.map((values, hour) => {
    const s = values.sort((x, y) => x - y);
    const q = (p: number) => (s.length ? percentile(s, p) : null);
    return { hour, n: s.length, p10: q(0.1), p50: q(0.5), p90: q(0.9) };
  });
}

export interface Step {
  from: number;
  to: number;
  delta: number;
}
export interface ProfileFacts {
  peak: HourStat | null;
  low: HourStat | null;
  rise: Step | null;
  fall: Step | null;
}

/** Hora pico, hora más baja y mayores cambios entre horas seguidas con datos. Para el UV, la baja es solo de día. */
export function profileFacts(stats: HourStat[], variable: string): ProfileFacts {
  const facts: ProfileFacts = { peak: null, low: null, rise: null, fall: null };
  stats.forEach((s, i) => {
    if (s.p50 === null) return;
    if (!facts.peak || s.p50 > facts.peak.p50!) facts.peak = s;
    const lowAllowed = variable !== "uv_index" || isDaylight(s.hour);
    if (lowAllowed && (!facts.low || s.p50 < facts.low.p50!)) facts.low = s;
    const previous = stats[i - 1]?.p50;
    if (previous === null || previous === undefined) return;
    const step = { from: s.hour - 1, to: s.hour, delta: s.p50 - previous };
    if (step.delta > 0 && (!facts.rise || step.delta > facts.rise.delta)) facts.rise = step;
    if (step.delta < 0 && (!facts.fall || step.delta < facts.fall.delta)) facts.fall = step;
  });
  return facts;
}

/** Punto de rocío (Magnus), CALCULADO a partir de temperatura y humedad relativa; sin categorías. */
export function dewPoint(temperature: number, humidity: number): number | null {
  if (humidity <= 0) return null;
  const g = Math.log(humidity / 100) + (17.62 * temperature) / (243.12 + temperature);
  return (243.12 * g) / (17.62 - g);
}

export interface Pair {
  ts: string;
  x: number;
  y: number;
}
export function pairs(a: SpaceAnalysis, first: string, second: string): Pair[] {
  const other = new Map(pointsOf(a, second).map((p) => [p.ts, p.mean]));
  return pointsOf(a, first).flatMap((p) => {
    const y = other.get(p.ts);
    return p.mean === null || y === null || y === undefined ? [] : [{ ts: p.ts, x: p.mean, y }];
  });
}

export function dewDays(a: SpaceAnalysis) {
  const byDate = new Map<string, number[]>();
  for (const p of pairs(a, "temperature", "relative_humidity")) {
    const dew = dewPoint(p.x, p.y);
    if (dew === null) continue;
    const date = localParts(p.ts, a.timezone).date;
    byDate.set(date, [...(byDate.get(date) ?? []), dew]);
  }
  return a.calendar.map(({ date }) => {
    const xs = byDate.get(date) ?? [];
    const value = (f: (v: number[]) => number | null) => (xs.length ? f(xs) : null);
    return {
      date,
      n: xs.length,
      min: value((v) => Math.min(...v)),
      mean: value(average),
      max: value((v) => Math.max(...v)),
    };
  });
}

export function pearson(data: Pair[]): number | null {
  const mx = average(data.map((p) => p.x));
  const my = average(data.map((p) => p.y));
  if (mx === null || my === null) return null;
  let xy = 0;
  let xx = 0;
  let yy = 0;
  for (const p of data) {
    xy += (p.x - mx) * (p.y - my);
    xx += (p.x - mx) ** 2;
    yy += (p.y - my) ** 2;
  }
  return xx && yy ? xy / Math.sqrt(xx * yy) : null;
}

export type Strength = "none" | "weak" | "moderate" | "strong" | "veryStrong";
export function strength(r: number): Strength {
  const v = Math.abs(r);
  if (v < 0.2) return "none";
  if (v < 0.4) return "weak";
  if (v < 0.6) return "moderate";
  return v < 0.8 ? "strong" : "veryStrong";
}

export interface Relation {
  x: string;
  y: string;
  n: number;
  /** `null` con menos de 30 horas pareadas o sin variación. */
  r: number | null;
}
const RELATED: [string, string][] = [
  ["uv_index", "temperature"],
  ["temperature", "relative_humidity"],
  ["uv_index", "occupancy"],
  ["temperature", "occupancy"],
];

/** UV frente a temperatura solo de día; las parejas con ocupación solo en horario de apertura. */
export function relations(a: SpaceAnalysis): Relation[] {
  const open = new Map(a.calendar.map((c) => [c.date, new Set(c.open_hours)]));
  return RELATED.filter(([x, y]) => has(a, x) && has(a, y)).map(([x, y]) => {
    const data = pairs(a, x, y).filter((p) => {
      const local = localParts(p.ts, a.timezone);
      if (y === "occupancy") return open.get(local.date)?.has(local.hour) ?? false;
      return x !== "uv_index" || isDaylight(local.hour);
    });
    return { x, y, n: data.length, r: data.length >= MIN_PAIRS ? pearson(data) : null };
  });
}

/** Horas (marca de tiempo) en que la media horaria de la condición alcanza su umbral. */
export function highHours(a: SpaceAnalysis, condition: Condition): Set<string> {
  const limit = thresholdOf(a, condition)?.value;
  const points = pointsOf(a, CONDITION_VARIABLE[condition]);
  return new Set(points.filter((p) => limit !== undefined && p.mean !== null && p.mean >= limit).map((p) => p.ts));
}

/** Ocupación media por día de la semana (0 = lunes) y hora; `null` donde no hay dato. */
export function occupancyGrid(a: SpaceAnalysis, condition?: Condition): (number | null)[][] {
  const only = condition ? highHours(a, condition) : null;
  const bins: number[][][] = Array.from({ length: 7 }, () => Array.from({ length: 24 }, () => []));
  for (const p of pointsOf(a, "occupancy")) {
    if (p.mean === null || (only && !only.has(p.ts))) continue;
    const { dow, hour } = localParts(p.ts, a.timezone);
    bins[dow]![hour]!.push(p.mean);
  }
  return bins.map((row) => row.map(average));
}

export interface WeeklySlot {
  condition: Condition;
  dow: number;
  hour: number;
  times: number;
  weeks: number;
}

/** Franja semanal en la que una condición alta se repite: al menos 3 semanas con ella y 2 de cada 3 con dato. */
export function weeklySlot(a: SpaceAnalysis, conditions: Condition[]): WeeklySlot | null {
  let best: WeeklySlot | null = null;
  for (const condition of conditions) {
    const high = highHours(a, condition);
    const slots = new Map<string, WeeklySlot>();
    for (const p of pointsOf(a, CONDITION_VARIABLE[condition])) {
      if (p.mean === null) continue;
      const { dow, hour } = localParts(p.ts, a.timezone);
      const slot = slots.get(`${dow}:${hour}`) ?? { condition, dow, hour, times: 0, weeks: 0 };
      slot.weeks += 1;
      if (high.has(p.ts)) slot.times += 1;
      slots.set(`${dow}:${hour}`, slot);
    }
    for (const s of slots.values()) {
      if (s.times < MIN_WEEKS || s.times / s.weeks < 2 / 3) continue;
      const better =
        !best ||
        s.times / s.weeks > best.times / best.weeks ||
        (s.times > best.times && s.times / s.weeks === best.times / best.weeks);
      if (better) best = s;
    }
  }
  return best;
}
