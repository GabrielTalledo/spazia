// Consultas y escrituras de activos: una clave por espacio para que la tabla, la ficha y el campo de la tarea
// compartan la misma lectura (FE-26, D-08).
import { useMutation, useQuery, useQueryClient } from "@tanstack/react-query";
import { createAsset, getAsset, listAssets, patchAsset, type Asset, type AssetPatch } from "./api";

export const assetKeys = {
  space: (spaceId: string) => ["assets", spaceId] as const,
  list: (spaceId: string) => ["assets", spaceId, "list"] as const,
  detail: (spaceId: string, assetId: string) => ["assets", spaceId, "detail", assetId] as const,
};

export const useAssets = (spaceId: string | undefined) =>
  useQuery({
    queryKey: assetKeys.list(spaceId ?? ""),
    queryFn: ({ signal }) => listAssets(spaceId as string, { signal }),
    enabled: Boolean(spaceId),
    staleTime: 30_000,
  });

export const useAsset = (spaceId: string, assetId: string) =>
  useQuery({
    queryKey: assetKeys.detail(spaceId, assetId),
    queryFn: ({ signal }) => getAsset(spaceId, assetId, { signal }),
    staleTime: 0,
  });

export function useCreateAsset(spaceId: string) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (body: Asset) => createAsset(spaceId, body),
    onSuccess: () => client.invalidateQueries({ queryKey: assetKeys.space(spaceId) }),
  });
}

export function usePatchAsset(spaceId: string, assetId: string) {
  const client = useQueryClient();
  return useMutation({
    mutationFn: (body: AssetPatch) => patchAsset(spaceId, assetId, body),
    onSuccess: () => client.invalidateQueries({ queryKey: assetKeys.space(spaceId) }),
  });
}
