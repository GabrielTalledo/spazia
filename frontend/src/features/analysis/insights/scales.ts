// Categorías en su orden y sus colores (siempre acompañados de texto), y recorte del análisis a las variables elegidas.
import type { EpisodeKind, SpaceAnalysis, ThresholdKey } from "./types";

export const LEVELS: Record<string, string[]> = {
  uv_index: ["low", "moderate", "high", "very_high", "extreme"],
  heat_index: ["none", "caution", "extreme_caution", "danger", "extreme_danger"],
  temperature: ["cold", "comfortable", "hot"],
  relative_humidity: ["dry", "comfortable", "humid"],
};

const mix = (share: number) => `color-mix(in oklab, var(--series-1) ${share}%, var(--surface))`;

export function levelColors(variable: string, level: string): { bg: string; fg: string } {
  const token = level.replace(/_/g, "-");
  if (variable === "uv_index") return { bg: `var(--cat-iuv-${token})`, fg: `var(--cat-iuv-${token}-fg)` };
  if (variable === "heat_index") {
    if (level === "none") return { bg: "var(--border-strong)", fg: "var(--fg)" };
    return { bg: `var(--cat-heat-${token})`, fg: `var(--cat-heat-${token}-fg)` };
  }
  if (level === "comfortable") return { bg: "var(--ok-bg)", fg: "var(--ok-fg)" };
  if (level === "hot" || level === "dry") return { bg: "var(--warn-bg)", fg: "var(--warn-fg)" };
  return { bg: mix(25), fg: "var(--fg)" };
}

/** Categoría más alta con algún minuto en el día; `null` si no hay ninguna. */
export function topLevel(variable: string, categories: { level: string; minutes: number }[]): string | null {
  const order = LEVELS[variable] ?? [];
  let best: string | null = null;
  for (const c of categories) {
    if (c.minutes > 0 && (best === null || order.indexOf(c.level) > order.indexOf(best))) best = c.level;
  }
  return best;
}

export const THRESHOLD_VARIABLE: Record<ThresholdKey, string> = {
  uv: "uv_index",
  temperature: "temperature",
  heat_index: "heat_index",
  humidity: "relative_humidity",
  jump_temperature: "temperature",
  jump_humidity: "relative_humidity",
  jump_uv: "uv_index",
};

/** Variables que una condición combinada necesita: de cada grupo, al menos una. */
const NEEDS: Record<EpisodeKind, string[][]> = {
  uv: [["uv_index"]],
  temperature: [["temperature"]],
  heat_index: [["heat_index"]],
  humidity: [["relative_humidity"]],
  uv_heat: [["uv_index"], ["temperature", "heat_index"]],
  heat_humidity: [["temperature", "heat_index"], ["relative_humidity"]],
};

/** El mismo análisis solo con las variables elegidas. */
export function onlyVariables(a: SpaceAnalysis, hidden: ReadonlySet<string>): SpaceAnalysis {
  if (!hidden.size) return a;
  const variables = a.variables.filter((v) => !hidden.has(v.code));
  const shown = new Set(variables.map((v) => v.code));
  const covers = (kind: EpisodeKind) => NEEDS[kind].every((group) => group.some((v) => shown.has(v)));
  return {
    ...a,
    variables,
    series: a.series.filter((s) => shown.has(s.variable)),
    days: a.days.filter((d) => shown.has(d.variable)),
    episodes: a.episodes.filter((e) => covers(e.kind)),
    occupancy_conditions: a.occupancy_conditions.filter((c) => shown.has("occupancy") && covers(c.kind)),
  };
}
