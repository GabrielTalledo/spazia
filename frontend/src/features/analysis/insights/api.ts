// Lectura del análisis de un periodo y guardado de sus umbrales (CAMBIO-022).
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { getJson, sendJson, withQuery } from "../../../api/http";
import type { Range } from "./data";
import type { SpaceAnalysis, ThresholdChange } from "./types";

const base = (spaceId: string) => `/api/v1/spaces/${encodeURIComponent(spaceId)}`;

export const useAnalysis = (spaceId: string, range: Range, enabled = true) =>
  useQuery({
    queryKey: ["analysis", "insights", spaceId, range.from, range.to],
    queryFn: ({ signal }) =>
      getJson<SpaceAnalysis>(withQuery(`${base(spaceId)}/analysis`, { from: range.from, to: range.to }), { signal }),
    enabled: Boolean(spaceId) && enabled,
    staleTime: 60_000,
  });

export function useSaveThresholds(spaceId: string) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (items: ThresholdChange[]) => sendJson("PUT", `${base(spaceId)}/analysis-thresholds`, { items }),
    onSuccess: () => client.invalidateQueries({ queryKey: ["analysis", "insights", spaceId] }),
  });
}
