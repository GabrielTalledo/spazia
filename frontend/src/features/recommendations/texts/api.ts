// Textos editables de las recomendaciones del espacio con los tipos generados de contracts/openapi (FE-109, RF-11, X-26).
import type { components } from "../../../api/schema";
import { getJson, sendJson, type GetOptions } from "../../../api/http";

export type RecommendationText = components["schemas"]["RecommendationText"];
type Lista = { items: RecommendationText[] };

const url = (spaceId: string) => `/api/v1/spaces/${encodeURIComponent(spaceId)}/recommendation-texts`;

export const listTexts = (spaceId: string, o?: GetOptions) => getJson<Lista>(url(spaceId), o).then((r) => r.items);
export const saveTexts = (spaceId: string, items: { recommendation_code: string; text: string }[]) =>
  sendJson<Lista>("PUT", url(spaceId), { items }).then((r) => r.items);
