// Reglas puras de Análisis: nombres legibles, fechas en hora del espacio y hallazgos escritos con reglas fijas
// (FE-77, FE-96). Los hallazgos vienen de `analisis/lib/hallazgos` del MVP, adaptados a los tipos del contrato.
import { t, type Key } from "../../i18n";
import { formatNumber, variableName } from "../../routes/panel/lib/format";
import { DEFAULT_TZ } from "../bookings/hooks";
import { addDays, zoneDate, zonedInstant } from "../bookings/model";
import type { Anomaly, AnomalyRule, Forecast, UviComparison } from "./api";

export const RULES: Record<AnomalyRule, Key> = {
  impossible_value: "analysis.rule.impossible",
  abrupt_jump: "analysis.rule.jump",
  hour_of_week_deviation: "analysis.rule.deviation",
};

export const nameOf = (code: string) =>
  code === "occupancy" || code === "people_count" ? t("analysis.occupancy") : variableName(code);

export const today = (now = Date.now()) => zoneDate(now, DEFAULT_TZ);
export const dateFrom = (days: number, now = Date.now()) => addDays(today(now), days);
/** Inicio (segundos Unix) del día civil en la zona del espacio; respeta cambios de horario de la zona. */
export const dayStart = (date: string, tz = DEFAULT_TZ) => Date.parse(zonedInstant(date, "00:00", tz)) / 1000;
/** Rango de fechas civiles como instantes ISO, que es lo que piden los patrones: del inicio de `from` al fin de `to`. */
export const instants = (range: { from: string; to: string }, tz = DEFAULT_TZ) => {
  const iso = (date: string) => new Date(dayStart(date, tz) * 1000).toISOString().replace(".000Z", "Z");
  return { from: iso(range.from), to: iso(addDays(range.to, 1)) };
};
export const hourLabel = (h: number) => `${String(h).padStart(2, "0")}:00`;

const MOMENT = new Intl.DateTimeFormat("es-PE", {
  timeZone: DEFAULT_TZ,
  day: "numeric",
  month: "short",
  hour: "2-digit",
  minute: "2-digit",
  hour12: false,
});
export const moment = (iso: string) => MOMENT.format(new Date(iso));
const DAY = new Intl.DateTimeFormat("es-PE", { timeZone: "UTC", weekday: "short", day: "numeric", month: "short" });
/** Fecha civil (AAAA-MM-DD) sin corrimiento por zona. */
export const dayLabel = (date: string) => DAY.format(new Date(`${date}T12:00:00Z`));

export const value = (v: number | null | undefined, unit?: string | null, digits = 1) =>
  v === null || v === undefined ? t("analysis.noData") : `${formatNumber(v, digits)}${unit ? ` ${unit}` : ""}`;

/** Punto más alto de una serie con huecos; `null` si no hay ningún dato. */
export function peak<T>(items: T[], of: (item: T) => number | null): { item: T; value: number } | null {
  let best: { item: T; value: number } | null = null;
  for (const item of items) {
    const v = of(item);
    if (v !== null && (!best || v > best.value)) best = { item, value: v };
  }
  return best;
}

export type Section = "anomalies" | "forecast" | "uvi";
export interface Finding {
  id: string;
  section: Section;
  text: string;
}

export interface Sources {
  days: number;
  anomalies?: { items: Anomaly[]; total: number };
  forecast?: Forecast;
  uvi?: UviComparison;
}

const finding = (id: string, section: Section, key: Key, params: Record<string, string | number>): Finding => ({
  id,
  section,
  text: t(key, params),
});

function anomalyFindings({ days, anomalies }: Sources): Finding[] {
  if (!anomalies) return [];
  const { items, total } = anomalies;
  if (total === 0 || items.length === 0) return [finding("quiet", "anomalies", "analysis.finding.quiet", { days })];
  const totalKey = total === 1 ? "analysis.finding.totalOne" : "analysis.finding.total";
  const out = [finding("total", "anomalies", totalKey, { n: total, days })];
  const counts = new Map<string, number>();
  for (const a of items) counts.set(a.variable, (counts.get(a.variable) ?? 0) + 1);
  const [code, n] = [...counts].sort((a, b) => b[1] - a[1])[0]!;
  if (counts.size > 1 && n > 1) {
    const params = { variable: nameOf(code), n, shown: items.length };
    out.push(finding("frequent", "anomalies", "analysis.finding.frequent", params));
  }
  const longest = peak(items, (a) => a.minutes)!;
  const params = {
    minutes: longest.value,
    variable: nameOf(longest.item.variable),
    when: moment(longest.item.started_at),
  };
  return [...out, finding("longest", "anomalies", "analysis.finding.longest", params)];
}

function forecastFindings({ forecast }: Sources): Finding[] {
  if (!forecast?.available) return [];
  const out: Finding[] = [];
  const people = peak(forecast.points, (p) => p.occupancy);
  if (people && people.value > 0) {
    const params = { hour: hourLabel(people.item.hour), n: formatNumber(people.value, 0) };
    out.push(finding("peak", "forecast", "analysis.finding.peak", params));
  }
  const uv = peak(forecast.points, (p) => p.uv_index);
  if (uv) {
    const params = { value: formatNumber(uv.value, 1), hour: hourLabel(uv.item.hour) };
    out.push(finding("uv", "forecast", "analysis.finding.uvPeak", params));
  }
  return out;
}

function uviFindings({ uvi }: Sources): Finding[] {
  if (!uvi?.official_available) return [];
  const gap = peak(uvi.hours, (h) => (h.difference === null ? null : Math.abs(h.difference)));
  if (!gap || gap.value < 1) return [];
  const params = { hour: hourLabel(gap.item.hour), value: formatNumber(gap.value, 1) };
  return [finding("gap", "uvi", "analysis.finding.uvGap", params)];
}

/** Los hechos del periodo primero; las estimaciones después, siempre rotuladas como referenciales en su frase. */
export const findings = (s: Sources): Finding[] => [...anomalyFindings(s), ...uviFindings(s), ...forecastFindings(s)];
