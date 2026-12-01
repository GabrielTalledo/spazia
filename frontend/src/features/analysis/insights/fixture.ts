// Análisis de ejemplo para las pruebas unitarias de esta carpeta; ninguna pantalla lo importa.
import type { Day, Point, SpaceAnalysis } from "./types";

/** El primer día es lunes. */
export const date = (day: number) => new Date(Date.UTC(2026, 10, 2 + day)).toISOString().slice(0, 10);
/** Instante en UTC de una hora local de Lima (UTC-5). */
export const at = (day: number, hour: number) => new Date(Date.UTC(2026, 10, 2 + day, hour + 5)).toISOString();

export type Curve = (hour: number, day: number) => number | null;

export const curves: Record<string, Curve> = {
  uv_index: (h) => (h >= 10 && h < 14 ? 9 : h >= 6 && h < 18 ? 2 : 0),
  temperature: (h) => (h >= 12 && h < 15 ? 33 : 20 + (h % 3)),
  relative_humidity: (h) => 60 + (h % 5),
  occupancy: (h) => (h >= 12 && h < 14 ? 15 : h >= 8 && h < 20 ? 4 : 0),
};

const unit: Record<string, string> = { uv_index: "UV", temperature: "°C", relative_humidity: "%", occupancy: "people" };

export function day(d: number, variable: string, over: Partial<Day> = {}): Day {
  const values = Array.from({ length: 24 }, (_, h) => curves[variable]!(h, d)!);
  const max = Math.max(...values);
  const min = Math.min(...values);
  return {
    date: date(d),
    variable,
    minutes: 1440,
    covered_minutes: 1440,
    expected_minutes: 1440,
    min,
    min_at: at(d, values.indexOf(min)),
    max,
    max_at: at(d, values.indexOf(max)),
    mean: values.reduce((s, v) => s + v, 0) / 24,
    minutes_above: variable === "occupancy" ? null : 180,
    longest_run_minutes: variable === "occupancy" ? null : 180,
    category_changes: variable === "uv_index" ? 4 : null,
    jumps: variable === "temperature" ? 2 : null,
    dose_sed: variable === "uv_index" ? 40 : null,
    categories: variable === "uv_index" ? [{ level: "very_high", minutes: 240 }] : [],
    ...over,
  };
}

export function analysis(days = 7, over: Partial<SpaceAnalysis> = {}): SpaceAnalysis {
  const all = Array.from({ length: days }, (_, d) => d);
  const codes = Object.keys(curves);
  const points = (variable: string): Point[] =>
    all.flatMap((d) =>
      Array.from({ length: 24 }, (_, h) => h).flatMap((h) => {
        const v = curves[variable]!(h, d);
        return v === null ? [] : [{ ts: at(d, h), mean: v, min: v, max: v, minutes: 60 }];
      }),
    );
  const reference: [SpaceAnalysis["thresholds"][number]["key"], number][] = [
    ["uv", 6],
    ["temperature", 32],
    ["humidity", 70],
  ];
  return {
    space_id: "s",
    from: date(0),
    to: date(days - 1),
    timezone: "America/Lima",
    enclosure: "open",
    capacity: 20,
    variables: codes.map((code) => ({ code, unit: unit[code]! })),
    thresholds: reference.map(([key, value]) => ({
      key,
      value,
      source: "reference",
      reference_value: value,
      alert_rule_value: null,
    })),
    calendar: all.map((d) => ({ date: date(d), open_hours: Array.from({ length: 15 }, (_, i) => i + 7) })),
    series: codes.map((variable) => ({ variable, points: points(variable) })),
    days: all.flatMap((d) => codes.map((variable) => day(d, variable))),
    episodes: [
      {
        kind: "uv",
        starts_at: at(0, 10),
        ends_at: at(0, 14),
        minutes: 240,
        peak: 9,
        peak_at: at(0, 10),
        people_max: 15,
      },
    ],
    occupancy_conditions: [{ kind: "uv", occupied_minutes: 600, high_minutes: 240, people_mean: 9, people_max: 15 }],
    ...over,
  };
}
