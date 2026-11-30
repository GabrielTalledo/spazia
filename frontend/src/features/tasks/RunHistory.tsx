// Historial de ejecuciones de una tarea (FE-118, D-16): resultado, intento y próximo reintento; las anteriores se piden
// con «Ver ejecuciones anteriores». Mientras alguna siga en curso se refresca sola.
import { History, TriangleAlert, X } from "lucide-react";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { usePrefs } from "../../theme/usePrefs";
import { formatLima } from "./format";
import { useRuns } from "./hooks";
import { RUN_LABEL } from "./model";

const TH = "px-2 py-1.5 text-left text-xs font-medium text-fg-2 whitespace-nowrap";
const TD = "px-2 py-1 text-sm text-fg whitespace-nowrap";

export function RunHistory({ taskId, name, onClose }: { taskId: string; name: string; onClose: () => void }) {
  const q = useRuns(taskId);
  const hour12 = usePrefs().hourFormat === "12h";
  const runs = q.data?.pages.flatMap((p) => p.items) ?? [];
  return (
    <section
      aria-labelledby="rh-t"
      className="grid min-w-0 content-start gap-2 rounded-card border border-border bg-surface p-(--pad-card) shadow-card transition-[opacity,transform] duration-(--dur-base) ease-spazia starting:translate-y-1 starting:opacity-0 motion-reduce:transition-none"
    >
      <div className="flex items-start gap-2">
        <span className="inline-flex size-7 shrink-0 items-center justify-center rounded-control bg-accent-soft text-accent">
          <History size={14} aria-hidden="true" />
        </span>
        <div className="min-w-0 flex-1">
          <h2 id="rh-t" className="truncate text-base font-semibold text-fg">
            {t("tasks.runs.title", { name })}
          </h2>
          <p className="text-xs text-fg-3">{t("tasks.runs.retryNote")}</p>
        </div>
        <Button variant="ghost" size="icon" aria-label={t("tasks.runs.close")} onClick={onClose}>
          <X size={14} aria-hidden="true" />
        </Button>
      </div>
      {q.status === "pending" ? (
        <div aria-hidden="true" className="grid gap-1">
          {[0, 1, 2].map((i) => (
            <Skeleton key={i} className="h-8" />
          ))}
        </div>
      ) : q.status === "error" ? (
        <EmptyState
          icon={TriangleAlert}
          title={t("tasks.runs.error")}
          hint={t("state.errorHint")}
          action={<Button onClick={() => void q.refetch()}>{t("state.retry")}</Button>}
        />
      ) : runs.length === 0 ? (
        <EmptyState icon={History} title={t("tasks.runs.empty")} hint={t("tasks.runs.emptyHint")} />
      ) : (
        <div className="overflow-x-auto" tabIndex={0} role="region" aria-label={t("tasks.runs.list")}>
          <table className="w-full border-collapse">
            <caption className="sr-only">{t("tasks.runs.list")}</caption>
            <thead className="border-b border-border bg-sunken">
              <tr>
                {(["for", "state", "attempt", "end", "retry"] as const).map((c) => (
                  <th key={c} scope="col" className={TH}>
                    {t(`tasks.runs.col.${c}`)}
                  </th>
                ))}
              </tr>
            </thead>
            <tbody className="divide-y divide-border">
              {runs.map((r) => (
                <tr key={r.task_run_id} className="h-8 transition-colors duration-(--dur-fast) hover:bg-hover">
                  <td className={`${TD} num`}>{formatLima(r.scheduled_for, hour12)}</td>
                  <td className={TD}>
                    <Badge tone={RUN_LABEL[r.status].tone}>{t(RUN_LABEL[r.status].key)}</Badge>
                  </td>
                  <td className={`${TD} num`}>{r.attempt}</td>
                  <td className={`${TD} num text-fg-2`}>
                    {r.finished_at ? formatLima(r.finished_at, hour12) : t("tasks.runs.inProgress")}
                  </td>
                  <td className={`${TD} num text-fg-2`}>
                    {r.retry_at
                      ? t("tasks.runs.retryAt", { when: formatLima(r.retry_at, hour12) })
                      : t("tasks.runs.noRetry")}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      )}
      {q.hasNextPage ? (
        <Button variant="outline" disabled={q.isFetchingNextPage} onClick={() => void q.fetchNextPage()}>
          {t("tasks.runs.more")}
        </Button>
      ) : null}
    </section>
  );
}
