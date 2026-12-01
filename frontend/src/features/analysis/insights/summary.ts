// Tarjetas de resumen: extremos y tiempo en condiciones altas, con su cambio frente al periodo anterior. «Lo más bajo»
// solo se busca entre días con cobertura suficiente (DPR-137).
import { daysOf, has, isSufficient } from "./data";
import type { Day, SectionId, SpaceAnalysis } from "./types";

export function extreme(a: SpaceAnalysis, variable: string, which: "max" | "min"): Day | null {
  let best: Day | null = null;
  for (const d of daysOf(a, variable)) {
    const v = d[which];
    if (v === null || (which === "min" && !isSufficient(d))) continue;
    if (!best || (which === "max" ? v > best.max! : v < best.min!)) best = d;
  }
  return best;
}

/** Minutos sobre el umbral en el periodo; `null` si no hay ningún minuto medido. */
export function minutesAbove(a: SpaceAnalysis, variable: string): number | null {
  const days = daysOf(a, variable).filter((d) => d.minutes > 0 && d.minutes_above !== null);
  return days.length ? days.reduce((s, d) => s + d.minutes_above!, 0) : null;
}

export type CardId = "tempMax" | "tempMin" | "uvMax" | "uvHigh" | "heatHigh" | "humidityHigh" | "occupancyPeak";

export interface Card {
  id: CardId;
  variable: string;
  section: SectionId;
  kind: "value" | "minutes";
  value: number | null;
  /** Instante del extremo; nulo en los acumulados. */
  at: string | null;
  date: string | null;
  /** Diferencia con el periodo anterior; nula si alguno de los dos no tiene dato. */
  delta: number | null;
  /** Días con dato que respaldan la cifra. */
  days: number;
}

const SPECS: [CardId, string, "max" | "min" | "above", SectionId][] = [
  ["tempMax", "temperature", "max", "days"],
  ["tempMin", "temperature", "min", "days"],
  ["uvMax", "uv_index", "max", "days"],
  ["uvHigh", "uv_index", "above", "exposure"],
  ["heatHigh", "heat_index", "above", "exposure"],
  ["humidityHigh", "relative_humidity", "above", "episodes"],
  ["occupancyPeak", "occupancy", "max", "occupancy"],
];

export function summary(a: SpaceAnalysis, previous?: SpaceAnalysis): Card[] {
  return SPECS.filter(([, variable]) => has(a, variable)).map(([id, variable, which, section]) => {
    const read = (source: SpaceAnalysis) => {
      if (which === "above") return { value: minutesAbove(source, variable), day: null };
      const d = extreme(source, variable, which);
      return { value: d ? d[which] : null, day: d };
    };
    const now = read(a);
    const before = previous ? read(previous).value : null;
    return {
      id,
      variable,
      section,
      kind: which === "above" ? "minutes" : "value",
      value: now.value,
      at: now.day ? (which === "min" ? now.day.min_at : now.day.max_at) : null,
      date: now.day?.date ?? null,
      delta: now.value === null || before === null ? null : now.value - before,
      days: daysOf(a, variable).filter((d) => d.minutes > 0).length,
    };
  });
}
