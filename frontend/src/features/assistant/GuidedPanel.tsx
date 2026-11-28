// Modo sin IA (FE-84, SPEC-019 R9): consultas guiadas que ejecutan las mismas herramientas sin el modelo. Los textos
// de cada consulta llegan del servidor ya en lenguaje claro; el resultado se muestra con su gráfico y sus datos.
import { ListChecks, Search, TriangleAlert } from "lucide-react";
import { useState } from "react";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { Module } from "../notifications/parts";
import type { GuidedQuery, GuidedResult } from "./api";
import { ChartView } from "./ChartView";
import { guidedProblem } from "./guided";
import { GuidedForm } from "./GuidedForm";
import { useGuidedQueries, useRunGuided } from "./hooks";
import type { Lookup } from "./present";
import { ResultCard } from "./ResultCard";

interface Props {
  spaceId: string;
  variables: string[];
  lookup: Lookup;
}

function Output({ data, lookup }: { data: GuidedResult; lookup: Lookup }) {
  return (
    <div className="motion-fade grid min-w-0 gap-2">
      <h3 className="text-sm font-semibold text-fg">{t("assistant.guided.result")}</h3>
      {data.chart ? <ChartView spec={data.chart} /> : null}
      <ResultCard key={data.result.result_id} result={data.result} lookup={lookup} open />
    </div>
  );
}

function Runner({ query, spaceId, variables, lookup }: Props & { query: GuidedQuery }) {
  const run = useRunGuided();
  return (
    <div className="grid min-w-0 content-start gap-3">
      <div>
        <h3 className="text-base font-semibold text-fg">{query.label}</h3>
        <p className="text-sm text-fg-2">{query.description}</p>
      </div>
      <GuidedForm
        query={query}
        spaceId={spaceId}
        variables={variables}
        busy={run.isPending}
        onRun={(body) => run.mutate({ key: query.guided_query_key, body })}
      />
      {run.isPending ? <Skeleton className="h-24" /> : null}
      {run.isError ? (
        <p role="alert" className="text-sm text-critical-fg">
          {t(guidedProblem(run.error))}
        </p>
      ) : null}
      {run.data && !run.isPending ? <Output data={run.data} lookup={lookup} /> : null}
      {run.isIdle ? <p className="text-sm text-fg-3">{t("assistant.guided.pick")}</p> : null}
    </div>
  );
}

export function GuidedPanel(props: Props) {
  const list = useGuidedQueries(true);
  const [chosen, setChosen] = useState<string | null>(null);
  const items = list.data?.items ?? [];
  const query = items.find((q) => q.guided_query_key === chosen) ?? items[0];

  let body;
  if (list.isPending) body = <Skeleton className="h-40" />;
  else if (list.isError)
    body = (
      <EmptyState
        icon={TriangleAlert}
        title={t("assistant.guided.error")}
        hint={t("state.errorHint")}
        action={<Button onClick={() => void list.refetch()}>{t("state.retry")}</Button>}
      />
    );
  else if (!query) body = <EmptyState icon={Search} title={t("assistant.guided.empty")} />;
  else
    body = (
      <div className="grid min-w-0 items-start gap-3 md:grid-cols-[minmax(0,240px)_minmax(0,1fr)]">
        <ul aria-label={t("assistant.guided.list")} className="grid gap-0.5">
          {items.map((q) => {
            const current = q.guided_query_key === query.guided_query_key;
            return (
              <li key={q.guided_query_key}>
                <button
                  type="button"
                  aria-pressed={current}
                  onClick={() => setChosen(q.guided_query_key)}
                  className={cn(
                    "w-full rounded-control border px-2 py-1.5 text-left text-sm transition-colors duration-(--dur-fast) hover:bg-hover",
                    current ? "border-accent bg-accent-soft font-medium text-fg" : "border-transparent text-fg-2",
                  )}
                >
                  {q.label}
                </button>
              </li>
            );
          })}
        </ul>
        <Runner key={`${query.guided_query_key}-${props.spaceId}`} query={query} {...props} />
      </div>
    );

  return (
    <Module icon={ListChecks} title={t("assistant.guided.title")} hint={t("assistant.guided.hint")}>
      {body}
    </Module>
  );
}
