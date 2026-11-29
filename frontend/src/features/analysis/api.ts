// Lecturas de Análisis con los tipos generados de contracts/openapi: anomalías, pronóstico referencial, IUV frente al
// pronóstico oficial y comparación de modelos (SPEC-028, FE-77, FE-71, FE-49).
import type { components } from "../../api/schema";
import { getJson, withQuery, type GetOptions } from "../../api/http";

type Schemas = components["schemas"];
export type Anomaly = Schemas["Anomaly"];
export type AnomalyRule = Anomaly["rule"];
export type AnomalyPage = Schemas["AnomalyPage"];
export type Forecast = Schemas["Forecast"];
export type UviComparison = Schemas["UviComparison"];
export type ModelComparison = Schemas["ModelComparison"];

const base = (spaceId: string) => `/api/v1/spaces/${encodeURIComponent(spaceId)}`;
export const getAnomalies = (spaceId: string, params: Record<string, string | undefined>, o?: GetOptions) =>
  getJson<AnomalyPage>(withQuery(`${base(spaceId)}/anomalies`, params), o);
export const getForecast = (spaceId: string, date: string, o?: GetOptions) =>
  getJson<Forecast>(withQuery(`${base(spaceId)}/forecast`, { date }), o);
export const getUvi = (spaceId: string, date: string, o?: GetOptions) =>
  getJson<UviComparison>(withQuery(`${base(spaceId)}/uvi-comparison`, { date }), o);

/** `campaign_id` se repite en la consulta; el 422 «sin muestras» llega como `ApiError` con su estado. */
export function getComparison(campaigns: string[], tolerance: number, o?: GetOptions) {
  const query = new URLSearchParams([
    ...campaigns.map((c): [string, string] => ["campaign_id", c]),
    ["tolerance", String(tolerance)],
  ]);
  return getJson<ModelComparison>(`/api/v1/validation/model-comparison?${query}`, o);
}
