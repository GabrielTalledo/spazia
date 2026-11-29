// Traducción de un resultado de herramienta a su vista legible (FE-74, FE-96): título humano y datos formateados.
// El nombre de la herramienta y los identificadores nunca llegan a la pantalla (constitución 10).
import type { MessageKey } from "../../i18n";
import type { ToolResult } from "./api";
import type { Lookup, ResultModel } from "./present";
import { opsPresenters } from "./resultsOps";
import { visitPresenters } from "./resultsVisit";

const TITLE: Record<string, MessageKey> = {
  get_current_conditions: "assistant.tool.conditions",
  get_recommendations: "assistant.tool.recommendations",
  get_availability: "assistant.tool.availability",
  list_my_reservations: "assistant.tool.reservations",
  best_time_window: "assistant.tool.window",
  peak_hours: "assistant.tool.peaks",
  list_events_and_closures: "assistant.tool.events",
  summarize_variable: "assistant.tool.summary",
  find_intervals: "assistant.tool.intervals",
  compare_periods: "assistant.tool.compare",
  hourly_profile: "assistant.tool.hourly",
  get_indicator: "assistant.tool.indicator",
  list_alerts: "assistant.tool.alerts",
  reservation_stats: "assistant.tool.bookingStats",
  data_quality: "assistant.tool.quality",
  node_status: "assistant.tool.node",
  find_anomalies: "assistant.tool.anomalies",
  relate_variables: "assistant.tool.relation",
  render_chart: "assistant.tool.chart",
  draft_announcement: "assistant.tool.draft",
  propose_action: "assistant.tool.proposal",
  propose_reservation: "assistant.tool.proposal",
  propose_reservation_cancellation: "assistant.tool.proposal",
  propose_space_closure: "assistant.tool.proposal",
};

/** Propuesta que dejó una herramienta, si dejó una: la tarjeta la usa para leerla, sin mostrar el identificador. */
export function proposalOf(result: ToolResult): string | null {
  const id = (result.data as { pending_action_id?: unknown } | null)?.pending_action_id;
  return typeof id === "string" && id ? id : null;
}

export const toolTitle = (tool: string): MessageKey => TITLE[tool] ?? "assistant.tool.other";

/** El núcleo delimita el texto libre para el modelo (`<dato_no_confiable>`); la persona lo lee sin esas marcas. */
function unwrap(value: unknown): unknown {
  if (typeof value === "string") return value.replace(/<\/?dato_no_confiable>/g, "");
  if (Array.isArray(value)) return value.map(unwrap);
  if (value && typeof value === "object")
    return Object.fromEntries(Object.entries(value).map(([key, item]) => [key, unwrap(item)]));
  return value;
}

/** Devuelve `null` si el resultado no tiene la forma esperada: se avisa en vez de mostrar datos a medias. */
export function describeResult(result: ToolResult, lookup: Lookup): ResultModel | null {
  const presenters = { ...visitPresenters, ...opsPresenters };
  const present = Object.hasOwn(presenters, result.tool) ? presenters[result.tool] : undefined;
  if (!present) return null;
  try {
    return present(unwrap(result.data) as never, lookup);
  } catch {
    return null;
  }
}
