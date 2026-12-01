// «Para decidir»: franjas del horario más favorables y más críticas según la mediana por hora de cada condición, cruzadas
// con la ocupación usual, y acciones sugeridas con reglas fijas. No asume que el espacio esté al aire libre.
import { has, pointsOf, profile, thresholdOf } from "./data";
import { CONDITION_VARIABLE, CONDITIONS, type Condition, type SpaceAnalysis } from "./types";

export interface Slot {
  from: number;
  /** Hora final, sin incluir. */
  to: number;
  conditions: Condition[];
  /** Ocupación usual más alta de la franja; nula si no se mide o no hay dato. */
  people: number | null;
}

export type ActionId = "shade" | "ventilation" | "comfort" | "hydration" | "reschedule" | "capacity" | "alert";

export interface Decision {
  favourable: Slot[];
  critical: Slot[];
  actions: ActionId[];
  /** Horas del horario con dato en alguna condición. */
  hours: number;
}

function ranges(hours: { hour: number; high: Condition[]; people: number | null }[]): Slot[] {
  const out: Slot[] = [];
  for (const h of hours) {
    const last = out[out.length - 1];
    if (last && last.to === h.hour && last.conditions.join() === h.high.join()) {
      last.to += 1;
      if (h.people !== null) last.people = Math.max(last.people ?? 0, h.people);
    } else out.push({ from: h.hour, to: h.hour + 1, conditions: h.high, people: h.people });
  }
  return out;
}

export function decide(a: SpaceAnalysis): Decision {
  const open = new Set(a.calendar.flatMap((c) => c.open_hours));
  const used = CONDITIONS.filter((c) => has(a, CONDITION_VARIABLE[c]));
  const profiles = used.map((c) => ({
    condition: c,
    limit: thresholdOf(a, c)?.value ?? Infinity,
    stats: profile(pointsOf(a, CONDITION_VARIABLE[c]), a.timezone),
  }));
  const people = has(a, "occupancy") ? profile(pointsOf(a, "occupancy"), a.timezone) : null;
  const hours = [...open]
    .sort((x, y) => x - y)
    .flatMap((hour) => {
      const seen = profiles.filter((p) => p.stats[hour]!.p50 !== null);
      if (!seen.length) return [];
      const high = seen.filter((p) => p.stats[hour]!.p50! >= p.limit).map((p) => p.condition);
      return [{ hour, high, people: people?.[hour]!.p50 ?? null }];
    });
  const worst = Math.max(0, ...hours.map((h) => h.high.length));
  const best = Math.min(...hours.map((h) => h.high.length));
  const critical = worst ? ranges(hours.filter((h) => h.high.length === worst)) : [];
  const favourable =
    hours.length && (!worst || best < worst) ? ranges(hours.filter((h) => h.high.length === best)) : [];
  return { favourable, critical, actions: actions(a, critical, favourable), hours: hours.length };
}

function actions(a: SpaceAnalysis, critical: Slot[], favourable: Slot[]): ActionId[] {
  const high = new Set(critical.flatMap((s) => s.conditions));
  if (!high.size) return [];
  const out: ActionId[] = [];
  const sun = high.has("uv");
  const heat = high.has("temperature") || high.has("heat_index");
  const damp = high.has("humidity");
  if (sun || heat || damp) {
    // Sin tipo de recinto indicado, el consejo sirve para cualquiera.
    if (a.enclosure === null) out.push("comfort");
    else if (a.enclosure === "closed") out.push("ventilation");
    else {
      if (sun || heat) out.push("shade");
      if (damp) out.push("ventilation");
    }
  }
  if (sun || heat || damp) out.push("hydration");
  const busy = Math.max(0, ...critical.map((s) => s.people ?? 0));
  if (busy > 0 && favourable.length) out.push("reschedule");
  if (a.capacity !== null && busy > 0) out.push("capacity");
  const missing = [...high].some((c) => {
    const th = thresholdOf(a, c);
    return c !== "heat_index" && th !== undefined && th.alert_rule_value === null;
  });
  if (missing) out.push("alert");
  return out;
}
