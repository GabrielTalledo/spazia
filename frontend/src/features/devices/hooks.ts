// Ganchos de consulta de la consola: el estado del nodo se sondea cada 30 s con ETag (SPEC-009 R5, D-08).
import { useQuery } from "@tanstack/react-query";
import { useEffect, useState } from "react";
import { ApiError } from "../../api/http";
import { useSpaces } from "../../app/useSpaces";
import { getNode, getNodeConfig, listNodes, type DeviceNode } from "./api";
import { nodeNames } from "./model";

export const POLL_MS = 30_000;
export const dkeys = {
  nodes: ["devices", "nodes"] as const,
  node: (id: string) => ["devices", "node", id] as const,
  config: (id: string) => ["devices", "config", id] as const,
};

/** Reloj compartido a baja frecuencia para las edades «hace 40 s». */
export function useNow(periodoMs = 15_000): number {
  const [ahora, setAhora] = useState(() => Date.now());
  useEffect(() => {
    const id = setInterval(() => setAhora(Date.now()), periodoMs);
    return () => clearInterval(id);
  }, [periodoMs]);
  return ahora;
}

export function useDeviceNodes() {
  const { espacios, todos } = useSpaces();
  const consulta = useQuery({
    queryKey: dkeys.nodes,
    queryFn: ({ signal }) => listNodes({ signal }),
    staleTime: 0,
    refetchInterval: POLL_MS,
  });
  const nodes: DeviceNode[] = consulta.data ?? [];
  const names = nodeNames(nodes, todos);
  return { ...consulta, nodes, names, espacios, todos };
}

/** Ficha: 404 y 403 se tratan igual (INV-05, DLT-037). */
export function useDeviceNode(id: string) {
  const consulta = useQuery({
    queryKey: dkeys.node(id),
    queryFn: ({ signal }) => getNode(id, { signal }),
    staleTime: 0,
    refetchInterval: POLL_MS,
  });
  const ausente =
    consulta.error instanceof ApiError && (consulta.error.status === 404 || consulta.error.status === 403);
  return { ...consulta, ausente };
}

/** Configuración: reposo sin sondeo; tras guardar (`desde`) la relee cada 5 s hasta confirmar o 60 s (R9, OC-03). */
export function useNodeConfig(id: string, desde: number | null) {
  return useQuery({
    queryKey: dkeys.config(id),
    queryFn: ({ signal }) => getNodeConfig(id, { signal }),
    staleTime: 0,
    refetchInterval: (consulta) =>
      desde === null || consulta.state.data?.in_sync || Date.now() - desde > 60_000 ? false : 5_000,
  });
}
