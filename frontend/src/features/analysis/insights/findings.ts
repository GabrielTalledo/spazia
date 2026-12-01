// Hallazgos automáticos con reglas fijas, sin modelo: cada uno trae cifra, fecha, número de datos y el bloque al que
// salta; van por importancia. Con menos de 7 días suficientes solo se dice lo observado (CAMBIO-022, DPR-137).
import { t, type Key, type Params } from "../../../i18n";
import {
  average,
  daysOf,
  has,
  isSufficient,
  localParts,
  MIN_TREND_DAYS,
  pointsOf,
  profile,
  profileFacts,
  relations,
  strength,
  weeklySlot,
} from "./data";
import * as f from "./format";
import { extreme, minutesAbove } from "./summary";
import { CONDITIONS, type Day, type Episode, type SectionId, type SpaceAnalysis } from "./types";

export interface Insight {
  id: string;
  section: SectionId;
  weight: number;
  text: string;
}

type Add = (id: string, section: SectionId, weight: number, key: Key, params: Params) => void;

export const sufficientDays = (a: SpaceAnalysis, variable: string) => daysOf(a, variable).filter(isSufficient).length;
export const fewData = (a: SpaceAnalysis) => !a.variables.some((v) => sufficientDays(a, v.code) >= MIN_TREND_DAYS);

/** Día con el valor más alto de una medida; solo cuentan los valores positivos. */
function topDay(days: Day[], of: (d: Day) => number | null): { day: Day; value: number } | null {
  let best: { day: Day; value: number } | null = null;
  for (const d of days) {
    const v = of(d);
    if (v !== null && v > 0 && (!best || v > best.value)) best = { day: d, value: v };
  }
  return best;
}

function extremes(a: SpaceAnalysis, add: Add) {
  const list: [string, "max" | "min", Key, number][] = [
    ["temperature", "max", "insights.finding.hottest", 100],
    ["uv_index", "max", "insights.finding.uvMax", 98],
    ["temperature", "min", "insights.finding.coldest", 62],
  ];
  for (const [variable, which, key, weight] of list) {
    const d = extreme(a, variable, which);
    if (!d || (variable === "uv_index" && !d.max)) continue;
    const at = which === "max" ? d.max_at : d.min_at;
    add(`${variable}-${which}`, "days", weight, key, {
      value: f.amount(d[which], variable),
      date: f.day(d.date),
      time: at ? f.clock(at, a.timezone) : "",
      n: d.minutes,
    });
  }
}

function episodes(a: SpaceAnalysis, add: Add) {
  const byKind = new Map<string, Episode[]>();
  for (const e of a.episodes) byKind.set(e.kind, [...(byKind.get(e.kind) ?? []), e]);
  for (const [kind, list] of byKind) {
    const longest = list.reduce((x, y) => (y.minutes > x.minutes ? y : x));
    const combined = kind === "uv_heat" || kind === "heat_humidity";
    add(`episode-${kind}`, "episodes", combined ? 90 : 85, "insights.finding.episode", {
      kind: f.kindName(longest.kind),
      duration: f.duration(longest.minutes),
      date: f.day(localParts(longest.starts_at, a.timezone).date),
      time: f.clock(longest.starts_at, a.timezone),
      n: list.length,
    });
  }
}

function comparison(a: SpaceAnalysis, previous: SpaceAnalysis, add: Add) {
  const meanMax = (s: SpaceAnalysis, variable: string) => {
    const values = daysOf(s, variable)
      .filter(isSufficient)
      .flatMap((d) => (d.max === null ? [] : [d.max]));
    return { mean: average(values), n: values.length };
  };
  for (const variable of ["temperature", "uv_index"]) {
    const now = meanMax(a, variable);
    const before = meanMax(previous, variable);
    if (now.mean === null || before.mean === null || Math.abs(now.mean - before.mean) < 0.5) continue;
    const key = now.mean > before.mean ? "insights.finding.compareUp" : "insights.finding.compareDown";
    add(`compare-${variable}`, "summary", 80, key, {
      variable: f.variable(variable),
      value: f.amount(Math.abs(now.mean - before.mean), variable),
      n: now.n,
      previous: before.n,
    });
  }
  const now = minutesAbove(a, "uv_index");
  const before = minutesAbove(previous, "uv_index");
  if (now !== null && before !== null && Math.abs(now - before) >= 30) {
    const key = now > before ? "insights.finding.uvTimeUp" : "insights.finding.uvTimeDown";
    add("compare-uv-time", "exposure", 79, key, { value: f.duration(Math.abs(now - before)), total: f.duration(now) });
  }
}

function occupancy(a: SpaceAnalysis, add: Add) {
  const peak = extreme(a, "occupancy", "max");
  if (peak?.max) {
    add("occupancy-peak", "occupancy", 70, "insights.finding.occupancyPeak", {
      value: f.amount(peak.max, "occupancy"),
      date: f.day(peak.date),
      time: peak.max_at ? f.clock(peak.max_at, a.timezone) : "",
      n: peak.minutes,
    });
  }
  for (const c of a.occupancy_conditions) {
    if (!c.occupied_minutes || !c.high_minutes) continue;
    const share = c.high_minutes / c.occupied_minutes;
    add(`occupancy-${c.kind}`, "occupancy", 72 + share * 10, "insights.finding.occupancyHigh", {
      share: f.percent(share),
      kind: f.kindName(c.kind),
      people: f.amount(c.people_max, "occupancy"),
      n: c.occupied_minutes,
    });
  }
}

function hourly(a: SpaceAnalysis, add: Add) {
  for (const variable of ["temperature", "uv_index"]) {
    if (!has(a, variable)) continue;
    const facts = profileFacts(profile(pointsOf(a, variable), a.timezone), variable);
    const days = daysOf(a, variable).filter((d) => d.minutes > 0).length;
    const trend = sufficientDays(a, variable) >= MIN_TREND_DAYS;
    for (const [kind, step] of [
      ["rise", facts.rise],
      ["fall", facts.fall],
    ] as const) {
      if (!step) continue;
      const key = `insights.finding.${kind}${trend ? "Trend" : "Seen"}` as Key;
      add(`${kind}-${variable}`, "profile", kind === "rise" ? 58 : 52, key, {
        variable: f.variable(variable),
        span: f.hourSpan(step.from, step.to),
        value: f.amount(Math.abs(step.delta), variable),
        n: days,
      });
    }
  }
}

function variability(a: SpaceAnalysis, add: Add) {
  const amplitude = topDay(daysOf(a, "temperature").filter(isSufficient), (d) =>
    d.max === null || d.min === null ? null : d.max - d.min,
  );
  if (amplitude) {
    add("amplitude", "variability", 42, "insights.finding.amplitude", {
      value: f.amount(amplitude.value, "temperature"),
      date: f.day(amplitude.day.date),
      n: amplitude.day.minutes,
    });
  }
  for (const { code } of a.variables) {
    const days = daysOf(a, code);
    const jumps = topDay(days, (d) => d.jumps);
    if (jumps) {
      add(`jumps-${code}`, "variability", 45, "insights.finding.jumps", {
        variable: f.variable(code),
        n: jumps.value,
        date: f.day(jumps.day.date),
        total: days.reduce((s, d) => s + (d.jumps ?? 0), 0),
      });
    }
    const changes = topDay(days, (d) => d.category_changes);
    if (changes && (code === "uv_index" || code === "heat_index")) {
      add(`changes-${code}`, "variability", 35, "insights.finding.changes", {
        variable: f.variable(code),
        n: changes.value,
        date: f.day(changes.day.date),
        data: changes.day.minutes,
      });
    }
  }
}

function patterns(a: SpaceAnalysis, add: Add) {
  const slot = weeklySlot(
    a,
    CONDITIONS.filter((c) => c === "uv" || c === "heat_index" || c === "humidity"),
  );
  if (slot) {
    add("weekly", "profile", 66, "insights.finding.weekly", {
      kind: f.kindName(slot.condition),
      day: f.weekday(slot.dow),
      span: f.hourSpan(slot.hour),
      n: slot.times,
      weeks: slot.weeks,
    });
  }
  const best = relations(a)
    .filter((r) => r.r !== null && Math.abs(r.r) >= 0.4)
    .sort((x, y) => Math.abs(y.r!) - Math.abs(x.r!))[0];
  if (best) {
    add("relation", "relations", 50, "insights.finding.relation", {
      x: f.variable(best.x),
      y: f.variable(best.y),
      strength: t(`insights.strength.${strength(best.r!)}` as Key),
      direction: t(best.r! > 0 ? "insights.direction.same" : "insights.direction.opposite"),
      n: best.n,
    });
  }
}

export function automaticFindings(a: SpaceAnalysis, previous?: SpaceAnalysis): Insight[] {
  const out: Insight[] = [];
  const add: Add = (id, section, weight, key, params) => out.push({ id, section, weight, text: t(key, params) });
  extremes(a, add);
  episodes(a, add);
  if (previous) comparison(a, previous, add);
  occupancy(a, add);
  hourly(a, add);
  variability(a, add);
  patterns(a, add);
  return out.sort((x, y) => y.weight - x.weight);
}
