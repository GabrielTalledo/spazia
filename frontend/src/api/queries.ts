// Clases de dato de D-08: estado actual (escribe el flujo o el sondeo), series (invalida el flujo) y catálogos (vigencia larga).
import { QueryClient } from "@tanstack/react-query";
import { ApiError } from "./http";

export const keys = {
  spaces: ["catalog", "spaces"] as const,
  variables: (spaceId: string) => ["catalog", "variables", spaceId] as const,
  current: (spaceId: string) => ["current", spaceId] as const,
  currentAll: ["current"] as const,
  seriesOf: (spaceId: string) => ["series", spaceId] as const,
  series: (spaceId: string, variable: string, from: string, to: string) =>
    ["series", spaceId, variable, from, to] as const,
  occupancy: (spaceId: string, from: string, to: string) => ["series", spaceId, "occupancy", from, to] as const,
};

const MIN = 60_000;
/** Vigencias por clase (D-08). */
export const STALE = { current: 30_000, series: 5 * MIN, catalog: 10 * MIN } as const;

/** Un 4xx no se reintenta; el resto, dos veces con espera exponencial de hasta 10 s. */
export function retryPolicy(intento: number, error: unknown): boolean {
  if (error instanceof ApiError && error.status >= 400 && error.status < 500) return false;
  return intento < 2;
}
export const retryDelay = (intento: number) => Math.min(1000 * 2 ** intento, 10_000);

export function createQueryClient(): QueryClient {
  return new QueryClient({
    defaultOptions: {
      queries: {
        staleTime: STALE.catalog,
        gcTime: 30 * MIN,
        retry: retryPolicy,
        retryDelay,
        // El flujo mantiene la caché al día; al enfocar solo revalida lo que el modo de conexión pida (live/mode.ts).
        refetchOnWindowFocus: false,
        refetchOnReconnect: false,
      },
    },
  });
}

/** Opciones por clase para los ganchos de las vistas. */
export const currentClass = { staleTime: STALE.current, gcTime: 5 * MIN };
export const seriesClass = { staleTime: STALE.series, gcTime: 15 * MIN };
export const catalogClass = { staleTime: STALE.catalog, gcTime: 30 * MIN };
