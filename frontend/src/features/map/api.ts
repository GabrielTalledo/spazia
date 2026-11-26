// Lecturas y escrituras del mapa con los tipos generados (FE-50, FE-104, FE-98, ADR-0012, X-26).
import type { components } from "../../api/schema";
import { getJson, withQuery, type GetOptions } from "../../api/http";
import { send, spaceUrl } from "../spaces/api";
import type { GeoPolygon } from "./geo";
import type { LayerId, MapBand, MapLayer } from "./layers";

type Schemas = components["schemas"];
export type Zone = Schemas["Zone"];
export type SpaceNode = Schemas["Node"];
export type Conditions = Schemas["CurrentConditions"];
type Space = Schemas["Space"];

export const listMapLayers = (id: string, o?: GetOptions) =>
  getJson<{ space_id: string; layers: MapLayer[] }>(`${spaceUrl(id)}/map-layers`, o);
export const setMapLayer = (id: string, layer: LayerId, bands: MapBand[], expectedVersion: number) =>
  send<MapLayer>("PUT", `${spaceUrl(id)}/map-layers/${layer}`, { bands, expected_version: expectedVersion });
export const resetMapLayer = (id: string, layer: LayerId) =>
  send<unknown>("DELETE", `${spaceUrl(id)}/map-layers/${layer}`);

export const setBoundary = (id: string, polygon: GeoPolygon, expectedVersion: number) =>
  send<Space>("PUT", `${spaceUrl(id)}/boundary`, { boundary_geojson: polygon, expected_version: expectedVersion });
export const setNodeLocation = (id: string, nodeId: string, lat: number, lon: number) =>
  send<unknown>("PUT", `${spaceUrl(id)}/nodes/${encodeURIComponent(nodeId)}/location`, { lat, lon });

export const listZones = (id: string, o?: GetOptions) => getJson<Zone[]>(`${spaceUrl(id)}/zones`, o);

/** Nodos del espacio (solo operador y administrador). */
export async function listSpaceNodes(id: string, o?: GetOptions): Promise<SpaceNode[]> {
  const pagina = await getJson<{ items: SpaceNode[] }>(withQuery("/api/v1/nodes", { space_id: id, limit: 100 }), o);
  return pagina.items;
}

/** Estado actual de varios espacios en una lectura (FE-98); el servidor recorta al alcance de la sesión. */
export const listSpaceConditions = (ids: readonly string[], o?: GetOptions) =>
  getJson<{ items: Conditions[] }>(withQuery("/api/v1/space-conditions", { space_ids: ids.slice(0, 50).join(",") }), o);
