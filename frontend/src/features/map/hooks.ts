// Consultas del mapa (FE-50, FE-104, FE-98): capas, nodos, zonas y estado de varios espacios con las clases de vigencia de D-08.
import { useQuery } from "@tanstack/react-query";
import { catalogClass, currentClass } from "../../api/queries";
import { listMapLayers, listSpaceConditions, listSpaceNodes, listZones } from "./api";

export const mapKeys = {
  layers: (id: string) => ["catalog", "map-layers", id] as const,
  nodes: (id: string) => ["catalog", "space-nodes", id] as const,
  zones: (id: string) => ["catalog", "zones", id] as const,
  conditions: (ids: readonly string[]) => ["current", "many", ...ids] as const,
};

/** Rangos de cada capa; sin contorno no se piden (el espacio no se dibuja). */
export function useMapLayers(id: string, enabled = true) {
  return useQuery({
    queryKey: mapKeys.layers(id),
    queryFn: ({ signal }) => listMapLayers(id, { signal }),
    enabled,
    ...catalogClass,
  });
}

/** Nodos del espacio: solo operador y administrador pueden leerlos. */
export function useSpaceNodes(id: string, enabled: boolean) {
  return useQuery({
    queryKey: mapKeys.nodes(id),
    queryFn: ({ signal }) => listSpaceNodes(id, { signal }),
    enabled,
    ...catalogClass,
  });
}

export function useZones(id: string, enabled: boolean) {
  return useQuery({
    queryKey: mapKeys.zones(id),
    queryFn: ({ signal }) => listZones(id, { signal }),
    enabled,
    ...catalogClass,
  });
}

/** Estado actual de varios espacios en una sola lectura (FE-98). */
export function useSpaceConditions(ids: readonly string[]) {
  return useQuery({
    queryKey: mapKeys.conditions(ids),
    queryFn: ({ signal }) => listSpaceConditions(ids, { signal }),
    enabled: ids.length > 0,
    ...currentClass,
  });
}
