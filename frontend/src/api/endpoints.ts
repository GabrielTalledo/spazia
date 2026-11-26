// Lecturas del panel con los tipos generados de contracts/openapi (X-26): ninguna forma de dato se declara a mano.
import type { components } from "./schema";
import { getJson, withQuery, type GetOptions } from "./http";

type Schemas = components["schemas"];
export type SpaceSummary = Schemas["SpaceSummary"];
export type Space = Schemas["Space"];
export type SpaceVariable = Schemas["SpaceVariable"];
export type CurrentConditions = Schemas["CurrentConditions"];
export type VariableState = Schemas["VariableState"];
export type OccupancyState = Schemas["OccupancyState"];
export type Series = Schemas["Series"];
export type SeriesPoint = Schemas["SeriesPoint"];
export type OccupancyPoint = Schemas["OccupancyPoint"];
export type OccupancySeries = Schemas["OccupancySeries"];

const base = (spaceId: string) => `/api/v1/spaces/${encodeURIComponent(spaceId)}`;

/** Espacios del actor, filtrados por el servidor según su rol (INV-05); sigue el cursor hasta agotarlo. */
export async function listSpaces(opciones?: GetOptions): Promise<SpaceSummary[]> {
  const todos: SpaceSummary[] = [];
  let cursor: string | undefined;
  do {
    const pagina = await getJson<{ items: SpaceSummary[]; next_cursor: string | null }>(
      withQuery("/api/v1/spaces", { limit: 100, cursor }),
      opciones,
    );
    todos.push(...pagina.items);
    cursor = pagina.next_cursor ?? undefined;
  } while (cursor);
  return todos;
}

export const getSpace = (spaceId: string, opciones?: GetOptions) => getJson<Space>(base(spaceId), opciones);
export const listVariables = (spaceId: string, opciones?: GetOptions) =>
  getJson<SpaceVariable[]>(`${base(spaceId)}/variables`, opciones);
export const getCurrent = (spaceId: string, opciones?: GetOptions) =>
  getJson<CurrentConditions>(`${base(spaceId)}/current`, opciones);

export interface Window {
  from: string;
  to: string;
}

/** Sin `granularity`: la elige el servidor para no pasar de 500 puntos (SPEC-008 R7). */
export const getSeries = (spaceId: string, variable: string, ventana: Window, opciones?: GetOptions) =>
  getJson<Series>(withQuery(`${base(spaceId)}/series`, { variable, ...ventana }), opciones);

export const getOccupancySeries = (spaceId: string, ventana: Window, opciones?: GetOptions) =>
  getJson<OccupancySeries>(withQuery(`${base(spaceId)}/occupancy/series`, { ...ventana }), opciones);
