// Consultas y decisiones de las acciones propuestas: la tarjeta del chat y la bandeja comparten caché, así una decisión
// se ve en los dos sitios (FE-203, FE-204).
import { useInfiniteQuery, useMutation, useQuery, useQueryClient, type InfiniteData } from "@tanstack/react-query";
import {
  confirmProposal,
  getProposal,
  listProposals,
  rejectProposal,
  type ProposedAction,
  type ProposedActionPage,
} from "./api";

export const pkeys = {
  item: (id: string) => ["assistant", "proposals", "item", id] as const,
  list: ["assistant", "proposals", "list"] as const,
};

export const useProposal = (id: string) =>
  useQuery({
    queryKey: pkeys.item(id),
    queryFn: ({ signal }) => getProposal(id, { signal }),
    retry: false,
    staleTime: 10_000,
  });

export const useProposalList = (status: "pending" | undefined) =>
  useInfiniteQuery({
    queryKey: [...pkeys.list, status ?? "all"],
    queryFn: ({ pageParam, signal }) => listProposals({ status, cursor: pageParam || undefined }, { signal }),
    initialPageParam: "",
    getNextPageParam: (last) => last.next_cursor || undefined,
    refetchInterval: 30_000,
  });

export function useDecision(id: string) {
  const client = useQueryClient();
  /** El nuevo estado se pone en su sitio, sin releer la lista: así la tarjeta conserva el resultado a la vista. */
  const save = (action: ProposedAction) => {
    client.setQueryData(pkeys.item(id), action);
    client.setQueriesData<InfiniteData<ProposedActionPage>>(
      { queryKey: pkeys.list },
      (data) =>
        data && {
          ...data,
          pages: data.pages.map((p) => ({ ...p, items: p.items.map((a) => (a.action_id === id ? action : a)) })),
        },
    );
  };
  /** Tras un rechazo del servidor se vuelve a leer el estado real en vez de suponerlo. */
  const reread = () =>
    getProposal(id).then(save, () => {
      void client.invalidateQueries({ queryKey: pkeys.item(id) });
      void client.invalidateQueries({ queryKey: pkeys.list });
    });
  const confirm = useMutation({
    mutationFn: () => confirmProposal(id),
    onSuccess: (outcome) => save(outcome.action),
    onError: () => void reread(),
  });
  const reject = useMutation({
    mutationFn: () => rejectProposal(id),
    onSuccess: save,
    onError: () => void reread(),
  });
  return { confirm, reject };
}
