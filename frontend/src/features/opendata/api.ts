// Lecturas y escrituras de los conjuntos de datos abiertos con los tipos de contracts/openapi (FE-90).
import { useMutation, useQueries, useQuery, useQueryClient } from "@tanstack/react-query";
import { getSpace, listVariables, type SpaceSummary } from "../../api/endpoints";
import { getJson, ProblemError, withQuery } from "../../api/http";
import type { Key } from "../../i18n";
import { variableName } from "../../routes/panel/lib/format";
import { id, send } from "../comms/api";
import { downloadRange, rowsUrl, type Dataset, type DatasetPatch } from "./model";

const URL_BASE = "/api/v1/open-data/datasets";
const KEY = ["open-data"];

export const useDatasets = () =>
  useQuery({ queryKey: KEY, queryFn: ({ signal }) => getJson<Dataset[]>(URL_BASE, { signal }) });

export type DatasetWrite =
  { action: "create"; body: Dataset } | { action: "update"; datasetId: string; body: DatasetPatch };

export function useDatasetWrite() {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (w: DatasetWrite) =>
      w.action === "create"
        ? send<Dataset>("POST", URL_BASE, w.body)
        : send<Dataset>("PATCH", `${URL_BASE}/${id(w.datasetId)}`, w.body),
    onSettled: () => void qc.invalidateQueries({ queryKey: KEY }),
  });
}

/** Espacios con la marca de datos públicos de su ficha; los demás se muestran deshabilitados. */
export function usePublicSpaces(spaces: readonly SpaceSummary[]) {
  const detail = useQueries({
    queries: spaces.map((s) => ({
      queryKey: ["open-data-space", s.space_id],
      queryFn: ({ signal }: { signal: AbortSignal }) => getSpace(s.space_id, { signal }),
      staleTime: 60_000,
    })),
  });
  return {
    loading: detail.some((q) => q.isPending),
    spaces: spaces.map((s, i) => ({ ...s, open: detail[i]?.data?.public_data_enabled === true })),
  };
}

/** Variables activas de los espacios elegidos, sin repetir, con su nombre legible. */
export function useVariableChoices(spaceIds: readonly string[]) {
  const lists = useQueries({
    queries: spaceIds.map((spaceId) => ({
      queryKey: ["open-data-variables", spaceId],
      queryFn: ({ signal }: { signal: AbortSignal }) => listVariables(spaceId, { signal }),
      staleTime: 60_000,
    })),
  });
  const codes = new Set(lists.flatMap((q) => (q.data ?? []).filter((v) => v.enabled).map((v) => v.code)));
  return [...codes].map((code) => ({ code, name: variableName(code) }));
}

/** La API pública elige el formato por `Accept`, así que la descarga se pide aquí y se entrega como archivo. */
export function useDownload() {
  return useMutation({
    mutationFn: async (dataset: Dataset) => {
      const url = withQuery(rowsUrl(dataset.slug), { ...downloadRange(dataset, new Date()), limit: 5000 });
      const response = await fetch(url, { headers: { Accept: "text/csv" } });
      if (!response.ok) throw new Error(String(response.status));
      const href = URL.createObjectURL(await response.blob());
      const link = Object.assign(document.createElement("a"), { href, download: `${dataset.slug}.csv` });
      link.click();
      URL.revokeObjectURL(href);
    },
  });
}

export function datasetFailure(e: unknown): Key {
  if (e instanceof ProblemError && e.status === 409) return "od.err.repeated";
  if (e instanceof ProblemError && e.status === 422) return "od.err.rule";
  return "od.err.save";
}
