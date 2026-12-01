// Lectura del desempeño de alarmas con los tipos generados de contracts/openapi.
import { useQuery } from "@tanstack/react-query";
import { getJson, withQuery, type GetOptions } from "../../api/http";
import type { components } from "../../api/schema";
import { periodRange, type Period } from "./model";

export type AlarmPerformance = components["schemas"]["AlarmPerformance"];
export type AlarmRuleRef = components["schemas"]["AlarmRuleRef"];

export const getAlarmPerformance = (spaceId: string, period: Period, o?: GetOptions) =>
  getJson<AlarmPerformance>(
    withQuery(`/api/v1/spaces/${encodeURIComponent(spaceId)}/alarm-performance`, periodRange(period, Date.now())),
    o,
  );

export const useAlarmPerformance = (spaceId: string, period: Period) =>
  useQuery({
    queryKey: ["alarm-performance", spaceId, period],
    queryFn: ({ signal }) => getAlarmPerformance(spaceId, period, { signal }),
    enabled: Boolean(spaceId),
    staleTime: 60_000,
  });
