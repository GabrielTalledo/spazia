// Episodios fuera de lo habitual con su regla, observado y referencia; filtros y paginación (FE-77, RF-33).
// Importado de `analisis/components/Anomalias` del MVP (DLT-029): tabla densa, fila apilada en móvil y la falla
// nunca se muestra como «sin anomalías».
import { Activity } from "lucide-react";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { ModuleNote } from "../../routes/panel/Module";
import { Module } from "../notifications/parts";
import { NativeSelect } from "../spaces/NativeSelect";
import { RowsSkeleton } from "../stats/parts";
import type { AnomalyRule } from "./api";
import { AnomalyRows } from "./AnomalyRows";
import type { useAnomalies } from "./hooks";
import { nameOf, RULES } from "./model";
import { Failed } from "./parts";

interface Props {
  query: ReturnType<typeof useAnomalies>;
  variables: string[];
  variable: string;
  rule: string;
  onVariable: (code: string) => void;
  onRule: (rule: string) => void;
}

function Filters({ variables, variable, rule, onVariable, onRule }: Omit<Props, "query">) {
  return (
    <div className="flex flex-wrap gap-2">
      <NativeSelect
        aria-label={t("analysis.anomalies.variable")}
        value={variable}
        onChange={(e) => onVariable(e.target.value)}
      >
        <option value="">{t("analysis.anomalies.allVariables")}</option>
        {variables.map((code) => (
          <option key={code} value={code}>
            {nameOf(code)}
          </option>
        ))}
      </NativeSelect>
      <NativeSelect aria-label={t("analysis.anomalies.rule")} value={rule} onChange={(e) => onRule(e.target.value)}>
        <option value="">{t("analysis.anomalies.allRules")}</option>
        {(Object.keys(RULES) as AnomalyRule[]).map((r) => (
          <option key={r} value={r}>
            {t(RULES[r])}
          </option>
        ))}
      </NativeSelect>
    </div>
  );
}

function Body({ query }: { query: Props["query"] }) {
  if (query.isPending) return <RowsSkeleton rows={5} />;
  if (query.isError && query.items.length === 0) return <Failed onRetry={() => void query.refetch()} />;
  if (query.items.length === 0)
    return <ModuleNote title={t("analysis.anomalies.empty")} hint={t("analysis.anomalies.emptyHint")} />;
  return (
    <>
      <AnomalyRows items={query.items} />
      <div className="flex flex-wrap items-center justify-between gap-2">
        <p role="status" className="num text-xs text-fg-3">
          {t("analysis.anomalies.count", { shown: query.items.length, total: query.total })}
        </p>
        {query.hasNextPage ? (
          <Button variant="outline" disabled={query.isFetchingNextPage} onClick={() => void query.fetchNextPage()}>
            {t("analysis.anomalies.more")}
          </Button>
        ) : null}
      </div>
    </>
  );
}

export function AnomaliesModule({ query, ...filters }: Props) {
  return (
    <Module icon={Activity} title={t("analysis.anomalies.title")} hint={t("analysis.anomalies.hint")}>
      <Filters {...filters} />
      <Body query={query} />
    </Module>
  );
}
