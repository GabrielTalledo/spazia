// Ganchos de las tareas programadas: lista paginada por cursor, alta y cambio con la caché al día, e historial de ejecuciones
// que se refresca solo mientras alguna siga en curso (FE-118).
import { useInfiniteQuery, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  createTask,
  listDraftNotices,
  listRuns,
  listTasks,
  updateTask,
  type ScheduledTask,
  type TaskRun,
  type TaskWrite,
} from "./api";

export const tkeys = {
  all: ["tasks"] as const,
  list: (admin: boolean, spaceId: string) => ["tasks", "list", admin, spaceId] as const,
  notices: (spaceId: string) => ["tasks", "notices", spaceId] as const,
  runs: (taskId: string) => ["tasks", "runs", taskId] as const,
};

type TaskPageData = { items: ScheduledTask[]; next_cursor: string | null };
type RunPageData = { items: TaskRun[]; next_cursor: string | null };

export const useTasks = (admin: boolean, spaceId: string, enabled: boolean) =>
  useInfiniteQuery({
    queryKey: tkeys.list(admin, spaceId),
    queryFn: ({ pageParam, signal }) => listTasks(spaceId || undefined, admin, pageParam, { signal }),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (ultima: TaskPageData) => ultima.next_cursor ?? undefined,
    enabled,
    staleTime: 15_000,
  });

export const useRuns = (taskId: string) =>
  useInfiniteQuery({
    queryKey: tkeys.runs(taskId),
    queryFn: ({ pageParam, signal }) => listRuns(taskId, pageParam, { signal }),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (ultima: RunPageData) => ultima.next_cursor ?? undefined,
    staleTime: 10_000,
    refetchInterval: (q) =>
      q.state.data?.pages.some((p) => p.items.some((r) => r.status === "running")) ? 10_000 : false,
  });

export function useSaveTask(admin: boolean) {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: ({ task, body }: { task: ScheduledTask | null; body: TaskWrite }) =>
      task ? updateTask(task, body, admin) : createTask(body, admin),
    onSuccess: () => void qc.invalidateQueries({ queryKey: tkeys.all }),
  });
}

export const useDraftNotices = (spaceId: string, enabled: boolean) =>
  useQuery({
    queryKey: tkeys.notices(spaceId),
    queryFn: ({ signal }) => listDraftNotices(spaceId, { signal }),
    enabled: enabled && spaceId !== "",
    staleTime: 10_000,
  });
