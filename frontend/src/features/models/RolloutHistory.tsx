// Despliegues recientes en filas de una línea (hora, operación, versión, nodos y estado); la fila abre el avance (FE-65).
import { History } from "lucide-react";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { Module } from "../notifications/parts";
import { countNodes, formatWhen } from "./format";
import type { useDeployments } from "./hooks";
import { groupRollouts, ROLLOUT_TONE, summaryState } from "./model";

export function RolloutHistory({
  query,
  selected,
  versionLabel,
  onSelect,
}: {
  query: ReturnType<typeof useDeployments>;
  selected: string | null;
  versionLabel: (id: string) => string;
  onSelect: (id: string) => void;
}) {
  const grupos = groupRollouts(query.data?.pages.flatMap((p) => p.items) ?? []);
  return (
    <Module title={t("models.hist.title")} hint={t("models.hist.hint")} icon={History}>
      {query.status === "pending" ? (
        <Skeleton className="h-24" />
      ) : query.status === "error" ? (
        <div className="grid justify-items-start gap-2">
          <p role="alert" className="text-sm text-critical-fg">
            {t("models.hist.error")}
          </p>
          <Button variant="outline" onClick={() => void query.refetch()}>
            {t("state.retry")}
          </Button>
        </div>
      ) : grupos.length === 0 ? (
        <EmptyState icon={History} title={t("models.hist.empty")} hint={t("models.hist.emptyHint")} />
      ) : (
        <ul aria-label={t("models.hist.title")} className="max-h-72 divide-y divide-border overflow-y-auto">
          {grupos.map((g) => {
            const estado = summaryState(g.deployments);
            const nombre = versionLabel(g.versionId);
            return (
              <li key={g.rolloutId}>
                <button
                  type="button"
                  aria-pressed={selected === g.rolloutId}
                  aria-label={t("models.hist.open", { name: `${nombre}, ${formatWhen(g.requestedAt)}` })}
                  onClick={() => onSelect(g.rolloutId)}
                  className={cn(
                    "flex min-h-8 w-full flex-wrap items-center gap-x-2 px-1 text-left text-sm text-fg transition-colors duration-(--dur-fast) hover:bg-hover motion-reduce:transition-none",
                    selected === g.rolloutId && "bg-accent-soft",
                  )}
                >
                  <span className="num shrink-0 text-xs text-fg-2">{formatWhen(g.requestedAt)}</span>
                  <span className="order-first min-w-0 basis-full truncate sm:order-none sm:flex-1 sm:basis-0">
                    <span className="text-fg-2">{t(`models.op.${g.operation}`)} </span>
                    <span className="font-medium">{nombre}</span>
                  </span>
                  <span className="num ml-auto shrink-0 text-xs text-fg-2 sm:ml-0">
                    {countNodes(g.deployments.length)}
                  </span>
                  <Badge tone={ROLLOUT_TONE[estado]}>
                    {t(estado === "rolling" ? "models.roll.resultRunning" : `models.state.${estado}`)}
                  </Badge>
                </button>
              </li>
            );
          })}
        </ul>
      )}
      {query.hasNextPage ? (
        <Button variant="outline" disabled={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()}>
          {t("models.hist.more")}
        </Button>
      ) : null}
    </Module>
  );
}
