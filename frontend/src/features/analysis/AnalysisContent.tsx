// Módulos de Análisis del espacio elegido: el resumen y los hallazgos miran el periodo completo y mañana; los filtros,
// fechas y variables solo cambian su propio módulo (FE-77, FE-49).
import { useState, type ReactNode } from "react";
import { useVariables } from "../../routes/panel/hooks/usePanelData";
import { AnomaliesModule } from "./AnomaliesModule";
import { Findings } from "./Findings";
import { ForecastModule } from "./ForecastModule";
import { useAnomalies, useForecast, useUvi, type AnomalyFilter } from "./hooks";
import { dateFrom, findings, today, type Section } from "./model";
import { ProfileModule } from "./ProfileModule";
import { Summary } from "./Summary";
import { UviModule } from "./UviModule";

/** Destino enfocable del «Ver el detalle» de un hallazgo. */
function Target({ id, children }: { id: Section; children: ReactNode }) {
  return (
    <div id={`analysis-${id}`} tabIndex={-1} className="grid min-w-0 scroll-mt-14 rounded-card *:min-w-0">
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

export function AnalysisContent({ spaceId, days }: { spaceId: string; days: number }) {
  const range = { from: dateFrom(-days), to: today() };
  const variables = (useVariables(spaceId).data ?? []).filter((v) => v.enabled).map((v) => v.code);
  const all = useAnomalies(spaceId, range);
  const tomorrow = useForecast(spaceId, dateFrom(1));
  const uvi = useUvi(spaceId, today());
  const anomalies = all.data ? { items: all.items, total: all.total } : undefined;
  return (
    <>
      <Summary
        days={days}
        total={anomalies?.total ?? null}
        loading={all.isPending}
        forecast={tomorrow.data}
        uvi={uvi.data}
      />
      <div className="grid items-start gap-(--gap) xl:grid-cols-2">
        <Findings
          items={findings({ days, anomalies, forecast: tomorrow.data, uvi: uvi.data })}
          loading={all.isPending || tomorrow.isPending}
        />
        <Forecasts spaceId={spaceId} />
      </div>
      <Anomalies spaceId={spaceId} range={range} variables={variables} />
      <div className="grid items-start gap-(--gap) xl:grid-cols-2">
        <ProfileModule spaceId={spaceId} range={range} variables={variables} />
        <Uvi spaceId={spaceId} />
      </div>
    </>
  );
}
