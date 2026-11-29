// Ganchos del tablero: un listado por espacio, movimiento optimista con vuelta atrás y las partes de la ficha (FE-15).
import { useMutation, useQueries, useQuery, useQueryClient } from "@tanstack/react-query";
import { useMe } from "../../app/useSession";
import { listUsers } from "../admin/api";
import * as api from "./api";
import type { BoardFilters, FromSource, WorkItem, WorkItemDetail, WorkStatus } from "./api";
import type { BoardItem } from "./model";

export const bkeys = {
  all: ["board"] as const,
  list: (spaceId: string, f: BoardFilters) => ["board", "list", spaceId, f] as const,
  item: (spaceId: string, itemId: string) => ["board", "item", spaceId, itemId] as const,
  checks: (spaceId: string, itemId: string) => ["board", "checks", spaceId, itemId] as const,
  comments: (spaceId: string, itemId: string) => ["board", "comments", spaceId, itemId] as const,
  events: (spaceId: string, itemId: string) => ["board", "events", spaceId, itemId] as const,
  alert: (spaceId: string, alertId: string) => ["board", "alert", spaceId, alertId] as const,
};

export function useBoard(spaceIds: readonly string[], filters: BoardFilters) {
  const queries = useQueries({
    queries: spaceIds.map((spaceId) => ({
      queryKey: bkeys.list(spaceId, filters),
      queryFn: ({ signal }: { signal: AbortSignal }) => api.listBoard(spaceId, filters, { signal }),
      staleTime: 15_000,
      refetchInterval: 60_000,
    })),
  });
  const items: BoardItem[] = queries.flatMap((q, i) =>
    (q.data ?? [])
      .filter((x) => Boolean(x.work_item_id))
      .map((x) => ({ ...x, work_item_id: x.work_item_id as string, spaceId: spaceIds[i] })),
  );
  return {
    items,
    pending: queries.some((q) => q.isPending),
    error: queries.length > 0 && queries.every((q) => q.isError),
    refetch: () => queries.forEach((q) => void q.refetch()),
  };
}

export const useInvalidateBoard = () => {
  const qc = useQueryClient();
  return () => void qc.invalidateQueries({ queryKey: bkeys.all });
};

/** Cambia el estado al instante en la columna y vuelve atrás si el servidor lo rechaza. */
export function useMove(filters: BoardFilters) {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: ({ item, status }: { item: BoardItem; status: WorkStatus }) =>
      api.updateItem(item.spaceId, item.work_item_id, { title: item.title, priority: item.priority, status }),
    onMutate: async ({ item, status }) => {
      const key = bkeys.list(item.spaceId, filters);
      await qc.cancelQueries({ queryKey: key });
      const previous = qc.getQueryData<WorkItemDetail[]>(key);
      qc.setQueryData<WorkItemDetail[]>(key, (list) =>
        list?.map((x) => (x.work_item_id === item.work_item_id ? { ...x, status } : x)),
      );
      return { key, previous };
    },
    onError: (_error, _vars, ctx) => ctx && qc.setQueryData(ctx.key, ctx.previous),
    onSettled: () => void qc.invalidateQueries({ queryKey: bkeys.all }),
  });
}

export const useItem = (spaceId: string, itemId: string) =>
  useQuery({
    queryKey: bkeys.item(spaceId, itemId),
    queryFn: ({ signal }) => api.getItem(spaceId, itemId, { signal }),
    retry: false,
  });

export function useSaveItem(spaceId: string, itemId: string) {
  const onSettled = useInvalidateBoard();
  return useMutation({ mutationFn: (body: WorkItem) => api.updateItem(spaceId, itemId, body), onSettled });
}

export function useCreateItem() {
  const onSettled = useInvalidateBoard();
  return useMutation({
    mutationFn: ({ spaceId, body }: { spaceId: string; body: WorkItem }) => api.createItem(spaceId, body),
    onSettled,
  });
}

export const useChecks = (spaceId: string, itemId: string) =>
  useQuery({
    queryKey: bkeys.checks(spaceId, itemId),
    queryFn: ({ signal }) => api.listChecks(spaceId, itemId, { signal }),
  });

export function useCheckActions(spaceId: string, itemId: string) {
  const onSettled = useInvalidateBoard();
  return {
    add: useMutation({ mutationFn: (label: string) => api.addCheck(spaceId, itemId, label), onSettled }),
    update: useMutation({
      mutationFn: ({ checkId, ...body }: { checkId: string; done?: boolean; label?: string }) =>
        api.updateCheck(spaceId, itemId, checkId, body),
      onSettled,
    }),
    remove: useMutation({ mutationFn: (checkId: string) => api.deleteCheck(spaceId, itemId, checkId), onSettled }),
  };
}

export function useAddComment(spaceId: string, itemId: string) {
  const onSettled = useInvalidateBoard();
  return useMutation({ mutationFn: (body: string) => api.addComment(spaceId, itemId, body), onSettled });
}

export const useAlertItems = (spaceId: string, alertId: string) =>
  useQuery({
    queryKey: bkeys.alert(spaceId, alertId),
    queryFn: ({ signal }) => api.listAlertItems(spaceId, alertId, { signal }),
    retry: false,
  });

export function useCreateFromAlert(spaceId: string, alertId: string) {
  const onSettled = useInvalidateBoard();
  return useMutation({ mutationFn: (body: FromSource) => api.createFromAlert(spaceId, alertId, body), onSettled });
}

export interface Person {
  id: string;
  name: string;
}

/**
 * Personas que se pueden elegir como responsable. El contrato solo deja listar personas al administrador; el resto
 * elige entre sí mismo y quienes ya figuran como responsables en las tareas cargadas. El servidor valida (422).
 */
export function usePeople(seen: readonly (Person | null | undefined)[]): Person[] {
  const me = useMe();
  const admin = useQuery({
    queryKey: ["board", "people"],
    queryFn: () => listUsers(),
    enabled: me.role === "admin",
    staleTime: 300_000,
  });
  const all: Person[] = [
    { id: me.user_id, name: me.display_name },
    ...(admin.data?.items ?? [])
      .filter((u) => u.role !== "user" && u.status !== "disabled" && u.user_id)
      .map((u) => ({ id: u.user_id as string, name: u.display_name })),
    ...seen.filter((p): p is Person => Boolean(p)),
  ];
  return [...new Map(all.map((p) => [p.id, p])).values()];
}
