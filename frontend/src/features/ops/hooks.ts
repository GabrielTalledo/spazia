// Ganchos de la vista de salud: sondeo suave y ensayos con relectura de la lista al guardar.
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { getBackups, getPlatformHealth, listDrills, recordDrill, updateDrill, type BackupDrillWrite } from "./api";

export const okeys = {
  health: ["ops", "health"] as const,
  backups: ["ops", "backups"] as const,
  drills: ["ops", "drills"] as const,
};

export const useHealth = () =>
  useQuery({
    queryKey: okeys.health,
    queryFn: ({ signal }) => getPlatformHealth({ signal }),
    staleTime: 15_000,
    refetchInterval: 30_000,
  });

export const useBackups = () =>
  useQuery({
    queryKey: okeys.backups,
    queryFn: ({ signal }) => getBackups({ signal }),
    staleTime: 30_000,
    refetchInterval: 60_000,
  });

export const useDrills = () =>
  useQuery({ queryKey: okeys.drills, queryFn: ({ signal }) => listDrills({ signal }), staleTime: 30_000 });

export function useSaveDrill() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: ({ id, body }: { id?: string; body: BackupDrillWrite }) =>
      id ? updateDrill(id, body) : recordDrill(body),
    onSuccess: () => {
      void qc.invalidateQueries({ queryKey: okeys.drills });
      void qc.invalidateQueries({ queryKey: okeys.backups });
    },
  });
}
