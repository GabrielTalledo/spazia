// Respuesta simulada del análisis de un espacio para las pruebas de navegador: cubre las fechas pedidas, deja la
// madrugada sin UV y una hora sin datos, para comprobar los huecos.
import type { components } from "../src/api/schema";
import { ESPACIO_ID } from "./apoyo";

type Schemas = components["schemas"];
type Analysis = Schemas["SpaceAnalysis"];

const UNITS: Record<string, string> = {
  uv_index: "UV",
  temperature: "°C",
  relative_humidity: "%",
  heat_index: "°C",
  occupancy: "people",
};
const CODES = Object.keys(UNITS);
const OPEN = Array.from({ length: 15 }, (_, i) => i + 7);

function dates(from: string, to: string): string[] {
  const out: string[] = [];
  for (let d = Date.parse(`${from}T00:00:00Z`); d <= Date.parse(`${to}T00:00:00Z`); d += 86_400_000) {
    out.push(new Date(d).toISOString().slice(0, 10));
  }
  return out;
}

/** Valor de una variable a una hora local; `null` es un hueco. */
function value(code: string, hour: number, day: number): number | null {
  if (hour === 3) return null;
  const sun = Math.max(0, Math.sin(((hour - 6) / 12) * Math.PI));
  const shift = (day % 3) * 0.4;
  if (code === "uv_index") return Math.round((10 * sun + shift * sun) * 10) / 10;
  if (code === "temperature") return Math.round((19 + 14 * sun + shift) * 10) / 10;
  if (code === "relative_humidity") return Math.round(88 - 32 * sun - shift);
  if (code === "heat_index") return Math.round((19 + 16 * sun + shift) * 10) / 10;
  return hour < 7 || hour > 21 ? 0 : 4 + ((hour * 7 + day) % 17);
}

/** Instante en UTC de una hora local de Lima (UTC-5). */
const at = (date: string, hour: number) =>
  new Date(Date.parse(`${date}T00:00:00-05:00`) + hour * 3_600_000).toISOString();

const THRESHOLDS: [Schemas["AnalysisThreshold"]["key"], number][] = [
  ["uv", 6],
  ["temperature", 32],
  ["heat_index", 32.2],
  ["humidity", 70],
  ["jump_temperature", 2],
  ["jump_humidity", 10],
  ["jump_uv", 3],
];

export const umbrales = (): Schemas["AnalysisThreshold"][] =>
  THRESHOLDS.map(([key, reference]) => ({
    key,
    value: reference,
    source: "reference",
    reference_value: reference,
    alert_rule_value: key === "uv" ? 8 : null,
  }));

export function analisis(from: string, to: string): Analysis {
  const all = dates(from, to);
  const series: Analysis["series"] = CODES.map((variable) => ({
    variable,
    points: all.flatMap((date, day) =>
      Array.from({ length: 24 }, (_, hour) => hour).flatMap((hour) => {
        const v = value(variable, hour, day);
        return v === null ? [] : [{ ts: at(date, hour), mean: v, min: v, max: v, minutes: 60 }];
      }),
    ),
  }));
  const days: Analysis["days"] = all.flatMap((date, day) =>
    CODES.map((variable) => {
      const peak = value(variable, 12, day)!;
      const uv = variable === "uv_index";
      return {
        date,
        variable,
        minutes: 1380,
        covered_minutes: 1380,
        expected_minutes: 1440,
        min: value(variable, 0, day)!,
        min_at: at(date, 0),
        max: peak,
        max_at: at(date, 12),
        mean: peak / 2,
        minutes_above: variable === "occupancy" ? null : 240,
        longest_run_minutes: variable === "occupancy" ? null : 180,
        category_changes: variable === "occupancy" ? null : 4,
        jumps: variable === "temperature" ? 1 : null,
        dose_sed: uv ? 42.5 : null,
        categories: uv
          ? [
              { level: "low", minutes: 960 },
              { level: "high", minutes: 180 },
              { level: "very_high", minutes: 240 },
            ]
          : variable === "heat_index"
            ? [
                { level: "none", minutes: 1100 },
                { level: "extreme_caution", minutes: 280 },
              ]
            : [],
      };
    }),
  );
  return {
    space_id: ESPACIO_ID,
    from,
    to,
    timezone: "America/Lima",
    enclosure: "semi_open",
    capacity: 40,
    variables: CODES.map((code) => ({ code, unit: UNITS[code]! })),
    thresholds: umbrales(),
    calendar: all.map((date) => ({ date, open_hours: OPEN })),
    series,
    days,
    episodes: all.slice(-3).map((date) => ({
      kind: "uv" as const,
      starts_at: at(date, 10),
      ends_at: at(date, 14),
      minutes: 240,
      peak: 10.4,
      peak_at: at(date, 12),
      people_max: 19,
    })),
    occupancy_conditions: [{ kind: "uv", occupied_minutes: 900, high_minutes: 240, people_mean: 9.5, people_max: 19 }],
  };
}
