// Consultas y escrituras de estadísticas con TanStack Query: claves por espacio y periodo, clases de caché del panel
// (catálogo para definiciones, series para agregados) y espacio activo resuelto desde la URL como en el resto de vistas.
import { keepPreviousData, useInfiniteQuery, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { useSearchParams } from "react-router";
import { catalogClass, seriesClass } from "../../api/queries";
import { SPACE_PARAM, useSpaces } from "../../app/useSpaces";
import {
  compareIndicator,
  deleteGoal,
  getPattern,
  getQuality,
  getReservationStats,
  listDefinitions,
  listGoals,
  listIndicatorValues,
  listReservationUsage,
  listWeeklyUsage,
  putGoal,
  type Granularity,
  type IndicatorGoal,
  type PatternKind,
  type QualityWindow,
  type Range,
} from "./api";

const k = {
  defs: ["stats", "definitions"] as const,
  values: (s: string, r: Range) => ["stats", "values", s, r.from, r.to] as const,
  cmp: (c: string, ids: string[], r: Range) => ["stats", "cmp", c, ids.join(","), r.from, r.to] as const,
  pattern: (s: string, v: string, kind: string, g: string, r: Range) =>
    ["stats", "pattern", s, v, kind, g, r.from, r.to] as const,
  quality: (s: string, w: string) => ["stats", "quality", s, w] as const,
  resStats: (s: string, r: Range) => ["stats", "res", s, r.from, r.to] as const,
  usage: (s: string, r: Range) => ["stats", "usage", s, r.from, r.to] as const,
  weekly: (s: string, r: Range) => ["stats", "weekly", s, r.from, r.to] as const,
  goals: (s: string) => ["stats", "goals", s] as const,
};
const vivo = { ...seriesClass, placeholderData: keepPreviousData };

/** Espacio activo (`?space=`), o el primero visible; las estadísticas siempre miran un espacio concreto. */
export function useStatsSpace() {
  const { espacios, status, refetch } = useSpaces();
  const [params] = useSearchParams();
  const space = espacios.find((e) => e.slug === params.get(SPACE_PARAM)) ?? espacios[0] ?? null;
  return { space, espacios, status, refetch };
}

export const useDefinitions = () =>
  useQuery({ queryKey: k.defs, queryFn: ({ signal }) => listDefinitions({ signal }), ...catalogClass });

export const useIndicatorValues = (spaceId: string, r: Range) =>
  useQuery({
    queryKey: k.values(spaceId, r),
    queryFn: ({ signal }) => listIndicatorValues(spaceId, r, { signal }),
    ...vivo,
  });

export const useComparison = (code: string, ids: string[], r: Range, enabled: boolean) =>
  useQuery({
    queryKey: k.cmp(code, ids, r),
    queryFn: ({ signal }) => compareIndicator(code, ids, r, { signal }),
    enabled: enabled && Boolean(code),
    ...vivo,
  });

export const usePattern = (spaceId: string, variable: string, kind: PatternKind, g: Granularity | null, r: Range) =>
  useQuery({
    queryKey: k.pattern(spaceId, variable, kind, g ?? "auto", r),
    queryFn: ({ signal }) => getPattern(spaceId, { variable, kind, granularity: g ?? undefined, ...r }, { signal }),
    enabled: Boolean(variable),
    ...vivo,
  });

export const useQuality = (spaceId: string, w: QualityWindow) =>
  useQuery({ queryKey: k.quality(spaceId, w), queryFn: ({ signal }) => getQuality(spaceId, w, { signal }), ...vivo });

export const useReservationStats = (spaceId: string, r: Range) =>
  useQuery({
    queryKey: k.resStats(spaceId, r),
    queryFn: ({ signal }) => getReservationStats(spaceId, r, { signal }),
    ...vivo,
  });

export const useWeeklyUsage = (spaceId: string, r: Range, enabled: boolean) =>
  useQuery({
    queryKey: k.weekly(spaceId, r),
    queryFn: ({ signal }) => listWeeklyUsage(spaceId, r, { signal }),
    enabled,
    ...vivo,
  });

export const useReservationUsage = (spaceId: string, r: Range, enabled: boolean) =>
  useInfiniteQuery({
    queryKey: k.usage(spaceId, r),
    queryFn: ({ signal, pageParam }) => listReservationUsage(spaceId, r, pageParam, { signal }),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (p) => p.next_cursor ?? undefined,
    enabled,
    ...seriesClass,
  });

export const useGoals = (spaceId: string, enabled = true) =>
  useQuery({
    queryKey: k.goals(spaceId),
    queryFn: ({ signal }) => listGoals(spaceId, { signal }),
    enabled,
    ...seriesClass,
  });

export function useGoalMutations(spaceId: string) {
  const qc = useQueryClient();
  const refrescar = () => void qc.invalidateQueries({ queryKey: k.goals(spaceId) });
  const guardar = useMutation({
    mutationFn: ({ code, goal }: { code: string; goal: IndicatorGoal }) => putGoal(spaceId, code, goal),
    onSuccess: refrescar,
  });
  const quitar = useMutation({ mutationFn: (code: string) => deleteGoal(spaceId, code), onSuccess: refrescar });
  return { guardar, quitar };
}
