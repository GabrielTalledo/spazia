// Consultas de Análisis con react-query; las anomalías paginan por cursor y conservan el total del servidor (FE-77).
import { keepPreviousData, useInfiniteQuery, useQuery } from "@tanstack/react-query";
import { catalogClass } from "../../api/queries";
import { getAnomalies, getForecast, getUvi } from "./api";

export interface AnomalyFilter {
  from: string;
  to: string;
  variable?: string;
  rule?: string;
}

export function useAnomalies(spaceId: string, filter: AnomalyFilter) {
  const query = useInfiniteQuery({
    queryKey: ["analysis", "anomalies", spaceId, filter],
    queryFn: ({ pageParam, signal }) =>
      getAnomalies(spaceId, { ...filter, cursor: pageParam || undefined, limit: "20" }, { signal }),
    initialPageParam: "",
    getNextPageParam: (last) => last.next_cursor || undefined,
    enabled: Boolean(spaceId),
    placeholderData: keepPreviousData,
    staleTime: 60_000,
  });
  return {
    ...query,
    items: query.data?.pages.flatMap((p) => p.items) ?? [],
    total: query.data?.pages[0]?.total ?? 0,
  };
}

export const useForecast = (spaceId: string, date: string) =>
  useQuery({
    queryKey: ["analysis", "forecast", spaceId, date],
    queryFn: ({ signal }) => getForecast(spaceId, date, { signal }),
    enabled: Boolean(spaceId),
    ...catalogClass,
  });

export const useUvi = (spaceId: string, date: string) =>
  useQuery({
    queryKey: ["analysis", "uvi", spaceId, date],
    queryFn: ({ signal }) => getUvi(spaceId, date, { signal }),
    enabled: Boolean(spaceId),
    staleTime: 5 * 60_000,
  });
