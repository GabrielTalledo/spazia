// Consultas del panel por clase de dato (D-08, SPEC-008): estado actual (lo escribe el flujo), series (ventana de 5 min) y catálogos.
import { useQuery } from "@tanstack/react-query";
import { getCurrent, getOccupancySeries, getSeries, getSpace, listVariables } from "../../../api/endpoints";
import { catalogClass, currentClass, keys, seriesClass } from "../../../api/queries";
import { alignedWindow } from "../../../api/window";
import { useGridNow } from "./useNow";

export const useVariables = (spaceId: string) =>
  useQuery({
    queryKey: keys.variables(spaceId),
    queryFn: ({ signal }) => listVariables(spaceId, { signal }),
    // Sin espacio elegido no hay catálogo que pedir (el asistente se abre así).
    enabled: Boolean(spaceId),
    ...catalogClass,
  });

export const useSpaceDetail = (spaceId: string) =>
  useQuery({
    queryKey: ["catalog", "space", spaceId],
    queryFn: ({ signal }) => getSpace(spaceId, { signal }),
    ...catalogClass,
  });

export const useCurrent = (spaceId: string) =>
  useQuery({
    queryKey: keys.current(spaceId),
    queryFn: ({ signal }) => getCurrent(spaceId, { signal }),
    ...currentClass,
  });

export const HORA_MS = 3_600_000;
export const RANGOS = {
  "1h": HORA_MS,
  "1d": 24 * HORA_MS,
  "7d": 7 * 24 * HORA_MS,
  "30d": 30 * 24 * HORA_MS,
  "1y": 365 * 24 * HORA_MS,
} as const;
export type RangeId = keyof typeof RANGOS;

export function useVariableSeries(spaceId: string, variable: string | undefined) {
  const { from, to } = alignedWindow(useGridNow(), RANGOS["1d"]);
  return useQuery({
    queryKey: keys.series(spaceId, variable ?? "", from, to),
    queryFn: ({ signal }) => getSeries(spaceId, variable ?? "", { from, to }, { signal }),
    enabled: Boolean(variable),
    ...seriesClass,
  });
}

export function useOccupancySeries(spaceId: string, rango: RangeId) {
  const { from, to } = alignedWindow(useGridNow(), RANGOS[rango]);
  return useQuery({
    queryKey: keys.occupancy(spaceId, from, to),
    queryFn: ({ signal }) => getOccupancySeries(spaceId, { from, to }, { signal }),
    ...seriesClass,
  });
}
