// Lectura de las recomendaciones vigentes con los tipos generados de contracts/openapi (FE-72, RF-14, X-26).
import type { components } from "../../api/schema";
import { getJson, type GetOptions } from "../../api/http";

type Schemas = components["schemas"];
export type Recommendation = Schemas["Recommendation"];
export type RecommendationLevel = Recommendation["level"];
export type ConditionIndex = Schemas["ConditionIndex"];
export type SeverityLevel = Schemas["SeverityLevel"];

export const listRecommendations = (spaceId: string, o?: GetOptions) =>
  getJson<Recommendation[]>(`/api/v1/spaces/${encodeURIComponent(spaceId)}/recommendations`, o);
