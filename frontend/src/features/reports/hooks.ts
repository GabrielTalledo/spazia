// Ganchos de los reportes: lista paginada que se refresca sola mientras alguno esté en cola o en proceso (FE-73) y la
// solicitud, que pone el nuevo reporte al inicio sin esperar a la siguiente consulta.
import { useInfiniteQuery, useMutation, useQuery, useQueryClient, type InfiniteData } from "@tanstack/react-query";
import { ApiError } from "../../api/http";
import {
  generateSummary,
  getInsights,
  getSummary,
  listReports,
  publishSummary,
  requestReport,
  type Report,
  type ReportCreate,
  type ReportSummary,
} from "./api";

export const rkeys = {
  list: (spaceId: string) => ["reports", spaceId] as const,
  summary: (spaceId: string, reportId: string) => ["reports", spaceId, "summary", reportId] as const,
};

type Page = { items: Report[]; next_cursor: string | null };

export const useReports = (spaceId: string) =>
  useInfiniteQuery({
    queryKey: rkeys.list(spaceId),
    queryFn: ({ pageParam, signal }) => listReports(spaceId, pageParam, { signal }),
    initialPageParam: undefined as string | undefined,
    getNextPageParam: (ultima: Page) => ultima.next_cursor ?? undefined,
    enabled: Boolean(spaceId),
    staleTime: 10_000,
    refetchInterval: (q) =>
      q.state.data?.pages.some((p) => p.items.some((r) => r.status === "queued" || r.status === "running"))
        ? 5_000
        : false,
  });

export function useRequestReport(spaceId: string) {
  const qc = useQueryClient();
  return useMutation({
    mutationFn: (body: ReportCreate) => requestReport(spaceId, body),
    onSuccess: (nuevo) => {
      qc.setQueryData<InfiniteData<Page>>(rkeys.list(spaceId), (datos) =>
        datos
          ? { ...datos, pages: datos.pages.map((p, i) => (i === 0 ? { ...p, items: [nuevo, ...p.items] } : p)) }
          : datos,
      );
      void qc.invalidateQueries({ queryKey: rkeys.list(spaceId) });
    },
  });
}

/** Resumen vigente de un reporte: `null` cuando todavía no se generó (404). */
export const useSummary = (spaceId: string, reportId: string) =>
  useQuery({
    queryKey: rkeys.summary(spaceId, reportId),
    queryFn: async ({ signal }): Promise<ReportSummary | null> => {
      try {
        return await getSummary(spaceId, reportId, { signal });
      } catch (e) {
        if (e instanceof ApiError && e.status === 404) return null;
        throw e;
      }
    },
    staleTime: 15_000,
  });

/** Lectura por reglas, sin IA: se pide solo cuando no hay resumen que mostrar. */
export const useRuleInsights = (spaceId: string, reportId: string, enabled: boolean) =>
  useQuery({
    queryKey: [...rkeys.summary(spaceId, reportId), "rules"] as const,
    queryFn: ({ signal }) => getInsights(spaceId, reportId, { signal }),
    enabled,
    staleTime: 60_000,
  });

/** Generar y publicar dejan el resumen nuevo en caché y releen la lista (la insignia del estado del resumen). */
export function useSummaryActions(spaceId: string, reportId: string) {
  const qc = useQueryClient();
  const done = (s: ReportSummary) => {
    qc.setQueryData(rkeys.summary(spaceId, reportId), s);
    void qc.invalidateQueries({ queryKey: rkeys.list(spaceId), exact: true });
  };
  const generate = useMutation({
    mutationFn: (force: boolean) => generateSummary(spaceId, reportId, force),
    onSuccess: done,
  });
  const publish = useMutation({ mutationFn: () => publishSummary(spaceId, reportId), onSuccess: done });
  return { generate, publish };
}
