// Ganchos del panel de IA: lecturas con relectura suave, listas paginadas por cursor y escrituras que refrescan lo mostrado.
import { keepPreviousData, useInfiniteQuery, useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import {
  getSettings,
  getUsage,
  listBlocks,
  listCalls,
  listSwitches,
  saveSettings,
  saveSwitch,
  type AssistantSettings,
  type BlockLayer,
  type CallFeature,
  type CallStatus,
  type GroupBy,
  type SwitchKey,
} from "./api";

export const akeys = {
  usage: (from: string, to: string, by: GroupBy) => ["ai-admin", "usage", from, to, by] as const,
  calls: (...p: unknown[]) => ["ai-admin", "calls", ...p] as const,
  blocks: (...p: unknown[]) => ["ai-admin", "blocks", ...p] as const,
  settings: ["ai-admin", "settings"] as const,
  switches: ["ai-admin", "switches"] as const,
};

export const useUsage = (from: string, to: string, by: GroupBy) =>
  useQuery({
    queryKey: akeys.usage(from, to, by),
    queryFn: ({ signal }) => getUsage(from, to, by, { signal }),
    placeholderData: keepPreviousData,
    staleTime: 30_000,
    refetchInterval: 60_000,
    retry: (n, e) => n < 1 && !(e instanceof Error && /_(403|404)$/.test(e.message)),
  });

export const useCalls = (r: { from: string; to: string }, feature?: CallFeature, status?: CallStatus) =>
  useInfiniteQuery({
    queryKey: akeys.calls(r.from, r.to, feature, status),
    queryFn: ({ pageParam, signal }) => listCalls({ ...r, feature, status, cursor: pageParam }, { signal }),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (p) => p.next_cursor ?? undefined,
    staleTime: 30_000,
  });

export const useBlocks = (r: { from: string; to: string }, layer?: BlockLayer) =>
  useInfiniteQuery({
    queryKey: akeys.blocks(r.from, r.to, layer),
    queryFn: ({ pageParam, signal }) => listBlocks({ ...r, layer, cursor: pageParam }, { signal }),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (p) => p.next_cursor ?? undefined,
    staleTime: 30_000,
  });

export const useSettings = () =>
  useQuery({ queryKey: akeys.settings, queryFn: ({ signal }) => getSettings({ signal }), staleTime: 30_000 });

export const useSwitches = () =>
  useQuery({ queryKey: akeys.switches, queryFn: ({ signal }) => listSwitches({ signal }), staleTime: 15_000 });

export function useSaveSettings() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (body: AssistantSettings) => saveSettings(body),
    onSuccess: (s) => {
      qc.setQueryData(akeys.settings, s);
      void qc.invalidateQueries({ queryKey: akeys.switches });
    },
  });
}

export function useSaveSwitch() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: ({ key, enabled }: { key: SwitchKey; enabled: boolean }) => saveSwitch(key, enabled),
    onSuccess: () => {
      void qc.invalidateQueries({ queryKey: akeys.switches });
      void qc.invalidateQueries({ queryKey: akeys.settings });
    },
  });
}
