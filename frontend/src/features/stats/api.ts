// Lecturas y escrituras de estadísticas con los tipos generados de contracts/openapi (RF-15, RF-23): catálogo y valores de
// indicadores (FE-46), patrones (FE-76), calidad por nodo (FE-47), reservas (FE-111, FE-12), metas (FE-86) y exportación (FE-48).
import type { components } from "../../api/schema";
import { ApiError, getJson, sendJson, withQuery, type GetOptions } from "../../api/http";

type Schemas = components["schemas"];
export type IndicatorDefinition = Schemas["IndicatorDefinition"];
export type IndicatorValue = Schemas["IndicatorValue"];
export type IndicatorComparison = Schemas["IndicatorComparison"];
export type Pattern = Schemas["Pattern"];
export type PatternKind = Pattern["kind"];
export type PatternCell = Schemas["PatternCell"];
export type Granularity = Pattern["granularity"];
export type NodeQuality = Schemas["NodeQuality"];
export type QualityWindow = NodeQuality["window"];
export type ReservationStats = Schemas["ReservationStats"];
export type ReservationUsage = Schemas["ReservationUsage"];
export type WeeklyReservationUsage = Schemas["WeeklyReservationUsage"];
export type IndicatorGoal = Schemas["IndicatorGoal"];
export type IndicatorGoalStatus = Schemas["IndicatorGoalStatus"];
export type GoalDirection = IndicatorGoal["direction"];
export type ExportDataset = components["parameters"]["q_dataset"];
export type ExportFormat = components["parameters"]["q_export_format"];

export interface Range {
  from: string;
  to: string;
}

const base = (spaceId: string) => `/api/v1/spaces/${encodeURIComponent(spaceId)}`;

export const listDefinitions = (o?: GetOptions) => getJson<IndicatorDefinition[]>("/api/v1/indicator-definitions", o);

export const listIndicatorValues = (spaceId: string, r: Range, o?: GetOptions) =>
  getJson<IndicatorValue[]>(withQuery(`${base(spaceId)}/indicators`, { from: r.from, to: r.to }), o);

export const compareIndicator = (code: string, spaceIds: string[], r: Range, o?: GetOptions) =>
  getJson<IndicatorComparison>(
    withQuery("/api/v1/indicator-comparison", {
      indicator_code: code,
      space_ids: spaceIds.join(","),
      from: r.from,
      to: r.to,
    }),
    o,
  );

export const getPattern = (
  spaceId: string,
  q: { variable: string; kind: PatternKind; granularity?: Granularity } & Range,
  o?: GetOptions,
) => getJson<Pattern>(withQuery(`${base(spaceId)}/patterns`, { ...q }), o);

export const getQuality = (spaceId: string, window: QualityWindow, o?: GetOptions) =>
  getJson<NodeQuality[]>(withQuery(`${base(spaceId)}/data-quality`, { window }), o);

export const getReservationStats = (spaceId: string, r: Range, o?: GetOptions) =>
  getJson<ReservationStats>(withQuery(`${base(spaceId)}/reservation-stats`, { ...r }), o);

export type UsagePage = { items: ReservationUsage[]; next_cursor: string | null };
export const listReservationUsage = (spaceId: string, r: Range, cursor?: string, o?: GetOptions) =>
  getJson<UsagePage>(withQuery(`${base(spaceId)}/reservation-usage`, { ...r, cursor, limit: 50 }), o);

export const listWeeklyUsage = (spaceId: string, r: Range, o?: GetOptions) =>
  getJson<WeeklyReservationUsage[]>(withQuery(`${base(spaceId)}/reservation-usage/weekly`, { ...r }), o);

export const listGoals = (spaceId: string, o?: GetOptions) =>
  getJson<IndicatorGoalStatus[]>(`${base(spaceId)}/indicator-goals`, o);

export const putGoal = (spaceId: string, code: string, goal: IndicatorGoal) =>
  sendJson<IndicatorGoalStatus>("PUT", `${base(spaceId)}/indicator-goals/${encodeURIComponent(code)}`, goal);

export const deleteGoal = (spaceId: string, code: string) =>
  sendJson<void>("DELETE", `${base(spaceId)}/indicator-goals/${encodeURIComponent(code)}`);

/** Nombre del archivo que propone el servidor en Content-Disposition; si falta, uno legible con el periodo. */
export function fileNameFrom(disposition: string | null, fallback: string): string {
  const m = disposition?.match(/filename\*?=(?:UTF-8'')?"?([^";]+)"?/i);
  return m ? decodeURIComponent(m[1]) : fallback;
}

/** Descarga del archivo exportado (CSV o Excel); un 422 indica periodo o resolución fuera de rango. */
export async function downloadExport(
  spaceId: string,
  q: { dataset: ExportDataset; format: ExportFormat; granularity?: Granularity } & Range,
): Promise<{ blob: Blob; name: string }> {
  const respuesta = await fetch(withQuery(`${base(spaceId)}/export`, { ...q }), { credentials: "same-origin" });
  if (!respuesta.ok) throw new ApiError(respuesta.status);
  const blob = await respuesta.blob();
  const name = fileNameFrom(respuesta.headers.get("Content-Disposition"), `${q.dataset}.${q.format}`);
  return { blob, name };
}
