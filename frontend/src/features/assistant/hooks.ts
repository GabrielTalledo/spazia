// Consultas y escrituras del asistente con react-query (FE-74, FE-84, FE-85): cupo, historial paginado, conversación
// abierta, borrado y consultas guiadas.
import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  deleteConversation,
  getConversation,
  getQuota,
  listConversations,
  listGuidedQueries,
  runGuidedQuery,
  type GuidedRun,
} from "./api";

export const akeys = {
  quota: ["assistant", "quota"] as const,
  conversations: ["assistant", "conversations"] as const,
  conversation: (id: string) => ["assistant", "conversation", id] as const,
  guided: ["assistant", "guided"] as const,
};

/** El cupo se refresca solo para notar el cambio de modo (interruptor o proveedor) sin recargar (FE-84). */
export const useQuota = (spaceId: string, enabled: boolean) =>
  useQuery({
    queryKey: [...akeys.quota, spaceId],
    queryFn: ({ signal }) => getQuota(spaceId, { signal }),
    enabled,
    staleTime: 10_000,
    refetchInterval: 30_000,
  });

export const useConversations = () =>
  useInfiniteQuery({
    queryKey: akeys.conversations,
    queryFn: ({ pageParam, signal }) => listConversations(pageParam, { signal }),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (last) => last.next_cursor ?? undefined,
  });

export const useConversation = (id: string | null) =>
  useQuery({
    queryKey: akeys.conversation(id ?? ""),
    queryFn: ({ signal }) => getConversation(id as string, { signal }),
    enabled: id !== null,
  });

export function useDeleteConversation() {
  const client = useQueryClient();
  return useMutation({
    mutationFn: deleteConversation,
    onSuccess: (_, id) => {
      client.removeQueries({ queryKey: akeys.conversation(id) });
      void client.invalidateQueries({ queryKey: akeys.conversations });
    },
  });
}

export const useGuidedQueries = (enabled: boolean) =>
  useQuery({
    queryKey: akeys.guided,
    queryFn: ({ signal }) => listGuidedQueries({ signal }),
    enabled,
    staleTime: 300_000,
  });

export const useRunGuided = () =>
  useMutation({ mutationFn: ({ key, body }: { key: string; body: GuidedRun }) => runGuidedQuery(key, body) });
