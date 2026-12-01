// Análisis del espacio elegido: primero el resumen y los hallazgos, luego el detalle. El periodo y las variables mandan
// sobre todo lo medido; los filtros de anomalías, el pronóstico y el IUV solo cambian su propio módulo (FE-77, FE-49).
import { lazy, Suspense, useState, type ReactNode } from "react";
import { useVariables } from "../../routes/panel/hooks/usePanelData";
import { Empty, LoadError, RowsSkeleton } from "../stats/parts";
import { AnomaliesModule } from "./AnomaliesModule";
import { Findings } from "./Findings";
import { ForecastModule } from "./ForecastModule";
import { useAnomalies, useForecast, useUvi, type AnomalyFilter } from "./hooks";
import { useAnalysis } from "./insights/api";
import { Controls, type Period } from "./insights/Controls";
import { lastDays, length, previousRange, rangeError, type Range } from "./insights/data";
import { automaticFindings, fewData } from "./insights/findings";
import { onlyVariables } from "./insights/scales";
import { SectionNav } from "./insights/SectionNav";
import { SummaryCards } from "./insights/SummaryCards";
import { ThresholdPanel } from "./insights/ThresholdPanel";
import { dateFrom, findings, today, type Section } from "./model";
import { UviModule } from "./UviModule";
import { t } from "../../i18n";

const Details = lazy(() => import("./insights/Details"));

/** Destino enfocable del salto a un módulo. */
function Target({ id, children }: { id: Section | "findings"; children: ReactNode }) {
  return (
    <div id={`analysis-${id}`} tabIndex={-1} className="grid min-w-0 scroll-mt-24 rounded-card *:min-w-0">
      {children}
    </div>
  );
}

function Anomalies({ spaceId, range, variables }: { spaceId: string; range: AnomalyFilter; variables: string[] }) {
  const [variable, setVariable] = useState("");
  const [rule, setRule] = useState("");
  const query = useAnomalies(spaceId, { ...range, variable: variable || undefined, rule: rule || undefined });
  return (
    <Target id="anomalies">
      <AnomaliesModule
        query={query}
        variables={variables}
        variable={variable}
        rule={rule}
        onVariable={setVariable}
        onRule={setRule}
      />
    </Target>
  );
}

function Uvi({ spaceId }: { spaceId: string }) {
  const [offset, setOffset] = useState(0);
  const query = useUvi(spaceId, dateFrom(offset));
  return (
    <Target id="uvi">
      <UviModule query={query} offset={offset} onOffset={setOffset} />
    </Target>
  );
}

function Forecasts({ spaceId }: { spaceId: string }) {
  const [date, setDate] = useState(() => dateFrom(1));
  const query = useForecast(spaceId, date);
  return (
    <Target id="forecast">
      <ForecastModule query={query} date={date} onDate={setDate} />
    </Target>
  );
}

/** Periodo elegido; un rango a medio escribir o inválido deja a la vista el último válido. */
function usePeriod() {
  const [period, setPeriod] = useState<Period>("7");
  const [custom, setCustom] = useState<Range>(() => lastDays(7, today()));
  const [applied, setApplied] = useState(custom);
  const onCustom = (r: Range) => {
    setCustom(r);
    if (!rangeError(r)) setApplied(r);
  };
  const range = period === "range" ? applied : lastDays(Number(period), today());
  return { period, onPeriod: setPeriod, custom, onCustom, range };
}

export function AnalysisContent({ spaceId }: { spaceId: string }) {
  const period = usePeriod();
  const { range } = period;
  const [compare, setCompare] = useState(false);
  const [hidden, setHidden] = useState<ReadonlySet<string>>(new Set());
  const toggle = (code: string) =>
    setHidden((set) => {
      const next = new Set(set);
      if (!next.delete(code)) next.add(code);
      return next;
    });

  const current = useAnalysis(spaceId, range);
  const before = useAnalysis(spaceId, previousRange(range), compare);
  const a = current.data && onlyVariables(current.data, hidden);
  const previous = compare && before.data ? onlyVariables(before.data, hidden) : undefined;

  const variables = (useVariables(spaceId).data ?? []).filter((v) => v.enabled).map((v) => v.code);
  const all = useAnomalies(spaceId, range);
  const tomorrow = useForecast(spaceId, dateFrom(1));
  const uvi = useUvi(spaceId, today());
  const anomalies = all.data ? { items: all.items, total: all.total } : undefined;
  const others = findings({
    days: length(range),
    anomalies,
    forecast: tomorrow.data,
    uvi: hidden.has("uv_index") ? undefined : uvi.data,
  });

  const measured = () => {
    if (!current.data || !a) {
      return current.isError ? <LoadError onRetry={() => void current.refetch()} /> : <RowsSkeleton rows={6} />;
    }
    if (!current.data.variables.length) return <Empty title={t("insights.empty")} hint="" />;
    if (!a.variables.length) return <Empty title={t("insights.noneSelected")} hint="" />;
    return <SummaryCards a={a} previous={previous} compare={compare} />;
  };

  return (
    <>
      <Controls
        {...period}
        compare={compare}
        onCompare={setCompare}
        a={current.data}
        hidden={hidden}
        onToggle={toggle}
        action={current.data ? <ThresholdPanel a={current.data} spaceId={spaceId} /> : undefined}
      />
      <SectionNav />
      {measured()}
      <Target id="findings">
        <Findings
          items={[...(a ? automaticFindings(a, previous) : []), ...others]}
          loading={current.isPending || all.isPending}
          few={Boolean(a?.variables.length) && fewData(a!)}
        />
      </Target>
      {a?.variables.length ? (
        <Suspense fallback={<RowsSkeleton rows={6} />}>
          <Details a={a} previous={previous} />
        </Suspense>
      ) : null}
      <Anomalies spaceId={spaceId} range={range} variables={variables} />
      <div className="grid items-start gap-(--gap) xl:grid-cols-2">
        <Forecasts spaceId={spaceId} />
        <Uvi spaceId={spaceId} />
      </div>
    </>
  );
}
