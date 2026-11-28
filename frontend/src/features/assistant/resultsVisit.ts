// Presentación de las herramientas disponibles para todos los roles (T-01 a T-07, FE-74): estado actual,
// recomendaciones, disponibilidad, reservas propias, mejor franja, afluencia y eventos.
import type { components } from "../../api/schema";
import { t, type MessageKey } from "../../i18n";
import {
  clock,
  count,
  day,
  fact,
  hourLabel,
  measure,
  missing,
  moment,
  named,
  range,
  tableOf,
  translate,
  weekday,
  type Lookup,
  type ResultModel,
} from "./present";

type S = components["schemas"];

const LEVEL: Record<string, MessageKey> = {
  low: "assistant.data.level.low",
  medium: "assistant.data.level.medium",
  high: "assistant.data.level.high",
};
const SEVERITY: Record<string, MessageKey> = {
  low: "assistant.data.severity.low",
  moderate: "assistant.data.severity.moderate",
  high: "assistant.data.severity.high",
  very_high: "assistant.data.severity.veryHigh",
  extreme: "assistant.data.severity.extreme",
};
const SLOT: Record<string, MessageKey> = {
  free: "assistant.data.slot.free",
  reserved: "assistant.data.slot.reserved",
  closed: "assistant.data.slot.closed",
  event: "assistant.data.slot.event",
  outside_hours: "assistant.data.slot.outside",
};
const BOOKING: Record<string, MessageKey> = {
  confirmed: "assistant.data.booking.confirmed",
  cancelled: "assistant.data.booking.cancelled",
  no_show: "assistant.data.booking.noShow",
  released: "assistant.data.booking.released",
  completed: "assistant.data.booking.completed",
};
const FACTOR: Record<string, MessageKey> = {
  uv_profile: "assistant.data.factor.uv",
  occupancy_profile: "assistant.data.factor.occupancy",
  scheduled_events: "assistant.data.factor.events",
  availability: "assistant.data.factor.availability",
};
const CLOSURE: Record<string, MessageKey> = {
  maintenance: "assistant.data.closure.maintenance",
  environmental: "assistant.data.closure.environmental",
  administrative: "assistant.data.closure.administrative",
};

function conditions(data: S["ToolOutGetCurrentConditions"], lookup: Lookup): ResultModel {
  const facts = data.items.flatMap((item) => [
    ...item.variables.map((v) => ({
      label: named(v.code),
      value: v.stale
        ? `${measure(v.value, lookup(v.code))} · ${t("assistant.data.outdated")}`
        : measure(v.value, lookup(v.code)),
    })),
    fact(
      "assistant.data.occupancy",
      item.occupancy.count === null
        ? translate(LEVEL, item.occupancy.level)
        : t("assistant.data.people", { n: item.occupancy.count }),
    ),
  ]);
  return facts.length ? { facts } : { notes: [t("assistant.data.empty")] };
}

function recommendations(data: S["ToolOutGetRecommendations"]): ResultModel {
  if (data.recommendations.length === 0) return { notes: [t("assistant.data.empty")] };
  return { notes: [...data.recommendations.map((r) => r.message), t("assistant.orientative")] };
}

const availability = (data: S["ToolOutGetAvailability"]) =>
  tableOf(
    ["assistant.data.hour", "assistant.tool.availability"],
    data.slots.map((s) => [`${clock(s.starts_at)} – ${clock(s.ends_at)}`, translate(SLOT, s.status)]),
  );

const reservations = (data: S["ToolOutListMyReservations"]) =>
  tableOf(
    ["assistant.data.when", "assistant.space", "assistant.data.value"],
    data.reservations.map((r) => [
      range(r.starts_at, r.ends_at),
      r.space_name ?? missing(),
      `${translate(BOOKING, r.status)} · ${t("assistant.data.party", { n: r.party_size })}`,
    ]),
  );

function bestWindow(data: S["ToolOutBestTimeWindow"]): ResultModel {
  const justification = data.justification.map((j) => ({
    label: translate(FACTOR, j.factor),
    value: count(j.value, 2),
  }));
  if (!data.window) return { facts: justification, notes: [t("assistant.data.noWindow")] };
  return {
    facts: [
      fact("assistant.data.window", `${day(data.date)}, ${clock(data.window.start)} – ${clock(data.window.end)}`),
      fact("assistant.data.severity", translate(SEVERITY, data.window.expected_severity)),
      ...justification,
    ],
    notes: [t("assistant.orientative")],
  };
}

const peaks = (data: S["ToolOutPeakHours"]) =>
  tableOf(
    ["assistant.data.day", "assistant.data.hour", "assistant.data.occupancy", "assistant.data.count"],
    data.peaks.map((p) => [weekday(p.weekday), hourLabel(p.hour), count(p.mean_occupancy), count(p.n, 0)]),
  );

const events = (data: S["ToolOutListEventsAndClosures"]) =>
  tableOf(
    ["assistant.data.when", "assistant.data.event", "assistant.data.explanation"],
    [
      ...data.events.map((e) => [range(e.starts_at, e.ends_at), t("assistant.data.event"), e.title]),
      ...data.closures.map((c) => [
        `${moment(c.starts_at)} – ${moment(c.ends_at)}`,
        t("assistant.data.closure"),
        `${translate(CLOSURE, c.reason)}: ${c.description}`,
      ]),
    ],
  );

export const visitPresenters: Record<string, (data: never, lookup: Lookup) => ResultModel> = {
  get_current_conditions: conditions,
  get_recommendations: recommendations,
  get_availability: availability,
  list_my_reservations: reservations,
  best_time_window: bestWindow,
  peak_hours: peaks,
  list_events_and_closures: events,
};
