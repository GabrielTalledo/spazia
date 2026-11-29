// Presentación de las herramientas de operación (T-08 a T-18, T-20 y T-21, FE-74): resúmenes, perfiles, alertas,
// reservas, calidad, nodo, anomalías y propuestas que requieren confirmación humana.
import type { components } from "../../api/schema";
import { t, type MessageKey } from "../../i18n";
import {
  count,
  day,
  fact,
  hourLabel,
  measure,
  missing,
  moment,
  named,
  percent,
  tableOf,
  translate,
  type Lookup,
  type ResultModel,
} from "./present";

type S = components["schemas"];

const ALERT: Record<string, MessageKey> = {
  low: "assistant.data.alert.low",
  medium: "assistant.data.alert.medium",
  high: "assistant.data.alert.high",
};
const ALERT_STATE: Record<string, MessageKey> = {
  open: "assistant.data.alertState.open",
  acknowledged: "assistant.data.alertState.acknowledged",
  closing: "assistant.data.alertState.closing",
  closed: "assistant.data.alertState.closed",
};
const INDICATOR: Record<string, MessageKey> = {
  "IND-13": "assistant.data.ind13",
  "IND-14": "assistant.data.ind14",
  "IND-15": "assistant.data.ind15",
  "IND-16": "assistant.data.ind16",
  "IND-17": "assistant.data.ind17",
  "IND-18": "assistant.data.ind18",
};
const indicatorName = (code: string) => t(INDICATOR[code] ?? "assistant.data.indOther");
/** Las claves de grupo que no son fechas (por ejemplo, de personas) no se muestran: se numeran. */
const groupName = (key: string, index: number) =>
  /^\d{4}-\d{2}-\d{2}/.test(key) ? day(key) : t("assistant.data.group", { n: index + 1 });

const statFacts = (rows: [MessageKey, number | null][], unit: ReturnType<Lookup>) =>
  rows.map(([label, value]) => fact(label, measure(value, unit)));

function summary(data: S["ToolOutSummarizeVariable"], lookup: Lookup): ResultModel {
  return {
    facts: [
      { label: t("assistant.guided.variable"), value: named(data.variable) },
      ...statFacts(
        [
          ["assistant.data.mean", data.mean],
          ["assistant.data.min", data.min],
          ["assistant.data.max", data.max],
          ["assistant.data.median", data.p50],
          ["assistant.data.p90", data.p90],
          ["assistant.data.p95", data.p95],
        ],
        lookup(data.variable),
      ),
      fact("assistant.data.count", count(data.n, 0)),
    ],
  };
}

const intervals = (data: S["ToolOutFindIntervals"]) =>
  tableOf(
    ["assistant.guided.from", "assistant.guided.to", "assistant.data.duration"],
    data.intervals.map((i) => [moment(i.start), moment(i.end), t("assistant.data.minutes", { n: i.duration_minutes })]),
  );

function compare(data: S["ToolOutComparePeriods"], lookup: Lookup): ResultModel {
  const unit = lookup(data.variable);
  const period = (p: S["ToolOutPeriodStat"]) =>
    `${measure(p.mean, unit)} (${day(p.from)} – ${day(p.to)}, ${t("assistant.data.count")}: ${count(p.n, 0)})`;
  return {
    facts: [
      { label: t("assistant.guided.variable"), value: named(data.variable) },
      fact("assistant.data.periodA", period(data.a)),
      fact("assistant.data.periodB", period(data.b)),
      fact("assistant.data.diff", measure(data.diff_abs, unit)),
      fact("assistant.data.diffRel", percent(data.diff_rel)),
    ],
  };
}

function hourly(data: S["ToolOutHourlyProfile"], lookup: Lookup): ResultModel {
  const unit = lookup(data.variable);
  return tableOf(
    [
      "assistant.data.hour",
      "assistant.data.p10",
      "assistant.data.median",
      "assistant.data.p90",
      "assistant.data.count",
    ],
    data.hours.map((h) => [
      hourLabel(h.hour),
      measure(h.p10, unit),
      measure(h.p50, unit),
      measure(h.p90, unit),
      count(h.n, 0),
    ]),
  );
}

const indicator = (data: S["ToolOutGetIndicator"]): ResultModel => ({
  facts: [
    { label: indicatorName(data.indicator_code), value: count(data.value, 2) },
    fact("assistant.data.day", day(data.day)),
    fact("assistant.data.completenessLabel", percent(data.completeness)),
  ],
});

const alerts = (data: S["ToolOutListAlerts"], lookup: Lookup) =>
  tableOf(
    ["assistant.data.when", "assistant.tool.alerts", "assistant.data.value"],
    data.alerts.map((a) => [
      moment(a.opened_at),
      `${translate(ALERT, a.severity)} · ${translate(ALERT_STATE, a.state)}`,
      a.variable ? `${named(a.variable)}: ${measure(a.trigger_value, lookup(a.variable))}` : missing(),
    ]),
  );

const bookingStats = (data: S["ToolOutReservationStats"]) =>
  tableOf(
    ["assistant.data.day", "assistant.tool.indicator", "assistant.data.value", "assistant.data.completenessLabel"],
    data.groups.flatMap((g, index) =>
      g.indicators.map((i) => [
        groupName(g.key, index),
        indicatorName(i.indicator_code),
        count(i.value, 2),
        percent(i.completeness),
      ]),
    ),
  );

const quality = (data: S["ToolOutDataQuality"]): ResultModel => ({
  facts: [
    fact("assistant.data.completenessLabel", percent(data.completeness)),
    fact("assistant.data.age", measure(data.age_p95_s, { unit: "s", digits: 0 })),
    fact("assistant.data.availabilityNode", percent(data.node_availability)),
  ],
});

function node(data: S["ToolOutNodeStatus"]): ResultModel {
  const heartbeat = data.last_heartbeat;
  return {
    facts: [
      fact("assistant.tool.node", t(data.node.online ? "assistant.data.online" : "assistant.data.offline")),
      fact("assistant.data.lastSignal", data.node.last_seen_at ? moment(data.node.last_seen_at) : missing()),
      fact("assistant.data.events", count(data.recent_events.length, 0)),
      ...(heartbeat ? [fact("assistant.data.when", moment(heartbeat.ts))] : []),
    ],
  };
}

const anomalies = (data: S["ToolOutFindAnomalies"], lookup: Lookup): ResultModel => {
  const empty = data.anomalies.length === 0;
  const notes = [empty && data.n !== 0 ? t("assistant.data.noAnomalies") : "", data.note ?? ""].filter(Boolean);
  if (empty) return { notes };
  const table = tableOf(
    ["assistant.data.when", "assistant.data.value", "assistant.data.explanation"],
    data.anomalies.map((a) => [moment(a.ts), measure(a.value, lookup(data.variable)), a.explanation]),
  );
  return notes.length > 0 ? { ...table, notes } : table;
};

const relation = (data: S["ToolOutRelateVariables"]): ResultModel => ({
  facts: [
    fact("assistant.guided.variable", data.variables.map(named).join(" · ")),
    fact("assistant.data.rho", count(data.rho, 2)),
    fact("assistant.data.count", count(data.n, 0)),
  ],
});

const draft = (data: S["ToolOutDraftAnnouncement"]): ResultModel => ({
  notes: [data.title, data.body, t("assistant.data.draftNote")],
});

const proposal = (): ResultModel => ({ notes: [t("assistant.data.proposalNote")] });

export const opsPresenters: Record<string, (data: never, lookup: Lookup) => ResultModel> = {
  summarize_variable: summary,
  find_intervals: intervals,
  compare_periods: compare,
  hourly_profile: hourly,
  get_indicator: indicator,
  list_alerts: alerts,
  reservation_stats: bookingStats,
  data_quality: quality,
  node_status: node,
  find_anomalies: anomalies,
  relate_variables: relation,
  draft_announcement: draft,
  propose_action: proposal,
};
