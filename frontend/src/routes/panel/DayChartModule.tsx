// Gráfico del día (SPEC-008 R11, R12): variable activa en 24 h con resumen, tabla accesible y la franja del día debajo;
// con los rangos del mapa de fondo cuando el espacio los tiene (IUI-F1-06).
import { useMemo } from "react";
import { ChartDataTable } from "../../charts/ChartDataTable";
import { LazyChart } from "../../charts/LazyChart";
import type { ChartBand } from "../../charts/Chart";
import { summarize } from "../../charts/summarize";
import type { OccupancySeries, SpaceVariable } from "../../api/endpoints";
import { t } from "../../i18n";
import { useVariableSeries } from "./hooks/usePanelData";
import { formatDateTime, formatClock, formatFixed, formatNumber, variableName } from "./lib/format";
import { DayStrip } from "./DayStrip";
import { Module, ModuleNote } from "./Module";
import { Button } from "../../components/ui/Button";
import { Skeleton } from "../../components/ui/Skeleton";

interface Props {
  spaceId: string;
  variable: SpaceVariable | undefined;
  occupancy: OccupancySeries | undefined;
  low: number | undefined;
  high: number | undefined;
  now: number;
  /** Rangos de nivel de la variable activa y su referencia, para el fondo del gráfico. */
  bands?: { items: ChartBand[]; note: string };
  className?: string;
}

// Alto mínimo del trazo; el módulo tiene un alto mínimo acotado (280 a 320 px) y no se estira con la ventana (CAMBIO-016).
const ALTO = 96;

export function DayChartModule({ spaceId, variable, occupancy, low, high, now, bands, className }: Props) {
  const consulta = useVariableSeries(spaceId, variable?.code);
  const nombre = variable ? variableName(variable.code) : "";
  const unidad = variable?.unit ?? "";
  const puntos = consulta.data?.points;
  const datos = useMemo(() => {
    if (!puntos) return null;
    return {
      times: puntos.map((p) => Date.parse(p.ts) / 1000),
      series: [{ label: nombre, values: puntos.map((p) => p.mean), token: "--series-1" }],
    };
  }, [puntos, nombre]);
  const resumen = useMemo(() => (puntos ? summarize(puntos) : null), [puntos]);
  const dig = variable?.precision ?? 1;
  const fmt = (v: number | null) => (v === null ? t("panel.noData") : formatNumber(v, dig));
  // El resumen va siempre con un decimal para que cuadre con las marcas del eje (H8 de la crítica de F6).
  const fmt1 = (v: number | null) => (v === null ? t("panel.noData") : formatFixed(v, 1));

  let cuerpo;
  if (!variable) cuerpo = <ModuleNote title={t("panel.emptyConditions")} hint={t("panel.emptyConditionsHint")} />;
  else if (consulta.isPending) cuerpo = <Skeleton style={{ height: ALTO }} />;
  else if (consulta.isError)
    cuerpo = (
      <ModuleNote
        title={t("panel.loadError")}
        hint={t("state.errorHint")}
        action={<Button onClick={() => void consulta.refetch()}>{t("state.retry")}</Button>}
      />
    );
  else if (!datos || !resumen || resumen.n === 0) cuerpo = <ModuleNote title={t("day.empty")} />;
  else {
    cuerpo = (
      <>
        <LazyChart
          times={datos.times}
          series={datos.series}
          height={ALTO}
          ariaLabel={t("day.aria", { name: nombre, min: fmt(resumen.min), max: fmt(resumen.max), gaps: resumen.gaps })}
          formatValue={(v) => `${formatNumber(v, dig)} ${unidad}`}
          formatTime={formatClock}
          bands={bands?.items}
          include={[resumen.min ?? NaN, resumen.max ?? NaN]}
        />
        {bands ? <p className="text-xs text-fg-2">{bands.note}</p> : null}
        <ChartDataTable
          caption={t("day.title", { name: nombre })}
          columns={[
            { key: "ts", label: t("chart.colTime"), format: (v) => formatDateTime(Date.parse(String(v)) / 1000) },
            { key: "mean", label: `${t("chart.colMean")} (${unidad})`, format: (v) => fmt(v as number | null) },
            { key: "n", label: t("chart.colReadings") },
          ]}
          rows={puntos ?? []}
        />
      </>
    );
  }
  return (
    <Module
      title={variable ? t("day.title", { name: nombre }) : t("panel.conditions")}
      actions={
        resumen && resumen.n > 0 ? (
          <span className="num text-sm text-fg-2">
            {t("day.summary", {
              min: fmt1(resumen.min),
              mean: fmt1(resumen.mean),
              max: fmt1(resumen.max),
              unit: unidad,
            })}
            {puntos && puntos.length > 0
              ? ` · ${t("day.completeness", { pct: Math.round((resumen.n / puntos.length) * 100) })}`
              : ""}
          </span>
        ) : undefined
      }
      className={className}
    >
      {cuerpo}
      <DayStrip occupancy={occupancy} low={low} high={high} now={now} />
    </Module>
  );
}
