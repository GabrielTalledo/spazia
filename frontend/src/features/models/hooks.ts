// Ganchos de modelos: catálogo de versiones, historial paginado y seguimiento del despliegue, que solo sondea mientras
// está en curso y al terminar refresca versiones e historial (FE-65, OC-03).
import { useInfiniteQuery, useQuery, useQueryClient } from "@tanstack/react-query";
import { useEffect } from "react";
import { getRollout, listDeployments, listVersions, type DeploymentPage } from "./api";
import { isOpen } from "./model";

export const ROLLOUT_POLL_MS = 5_000;

export const mkeys = {
  all: ["models"] as const,
  versions: ["models", "versions"] as const,
  deployments: ["models", "deployments"] as const,
  rollout: (id: string) => ["models", "rollout", id] as const,
};

export const useVersions = () =>
  useQuery({ queryKey: mkeys.versions, queryFn: ({ signal }) => listVersions({ signal }), staleTime: 15_000 });

export const useDeployments = () =>
  useInfiniteQuery({
    queryKey: mkeys.deployments,
    queryFn: ({ pageParam, signal }) => listDeployments(pageParam, { signal }),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (ultima: DeploymentPage) => ultima.next_cursor ?? undefined,
    staleTime: 10_000,
    refetchInterval: (q) =>
      q.state.data?.pages.some((p) => p.items.some((d) => d.status === "pending" || d.status === "deploying"))
        ? 15_000
        : false,
  });

export function useRollout(id: string) {
  const cliente = useQueryClient();
  const consulta = useQuery({
    queryKey: mkeys.rollout(id),
    queryFn: ({ signal }) => getRollout(id, { signal }),
    staleTime: 0,
    refetchInterval: (q) => (q.state.data && isOpen(q.state.data.state) ? ROLLOUT_POLL_MS : false),
  });
  const estado = consulta.data?.state;
  useEffect(() => {
    if (!estado) return;
    void cliente.invalidateQueries({ queryKey: mkeys.versions });
    void cliente.invalidateQueries({ queryKey: mkeys.deployments });
  }, [estado, cliente]);
  return consulta;
}
