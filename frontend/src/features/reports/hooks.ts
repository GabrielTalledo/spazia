// Ganchos de los reportes: lista paginada que se refresca sola mientras alguno esté en cola o en proceso (FE-73) y la
// solicitud, que pone el nuevo reporte al inicio sin esperar a la siguiente consulta.
import { useInfiniteQuery, useMutation, useQueryClient, type InfiniteData } from "@tanstack/react-query";
import { listReports, requestReport, type Report, type ReportCreate } from "./api";

export const rkeys = {
  list: (spaceId: string) => ["reports", spaceId] as const,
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
