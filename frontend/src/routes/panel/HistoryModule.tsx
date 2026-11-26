// Historial de ocupación (FE-42, RF-08, SPEC-008 R7): cinco rangos, granularidad rotulada por el servidor, huecos como huecos y tabla equivalente.
import { useMemo } from "react";
import { ChartDataTable } from "../../charts/ChartDataTable";
import { LazyChart } from "../../charts/LazyChart";
import { Button } from "../../components/ui/Button";
import { Skeleton } from "../../components/ui/Skeleton";
import { t, type MessageKey } from "../../i18n";
import { cn } from "../../lib/cn";
import { RANGOS, useOccupancySeries, type RangeId } from "./hooks/usePanelData";
import { formatClock, formatDateTime, formatNumber } from "./lib/format";
import { completeness, isGap, occupancyChart, occupancySummary } from "./lib/occupancy";
import { Module, ModuleNote } from "./Module";

interface Props {
  spaceId: string;
  range: RangeId;
  onRange: (r: RangeId) => void;
}

const ALTO = 120;

export function HistoryModule({ spaceId, range, onRange }: Props) {
  const consulta = useOccupancySeries(spaceId, range);
  const puntos = consulta.data?.points;
  const datos = useMemo(() => {
    if (!puntos) return null;
    const { times, values } = occupancyChart(puntos);
    const maximos = puntos.map((p) => (isGap(p) ? null : p.max));
    return {
      times,
      series: [
        { label: t("chart.colMean"), values, token: "--series-2" },
        { label: t("chart.colMax"), values: maximos, token: "--series-6" },
      ],
    };
  }, [puntos]);
  const resumen = useMemo(() => (puntos ? occupancySummary(puntos) : null), [puntos]);
  const completitud = puntos ? completeness(puntos) : null;
  const gran = consulta.data ? t(`hist.gran.${consulta.data.granularity}`) : "";
  const formatoHora = range === "1h" || range === "1d" ? formatClock : formatDateTime;

  const selector = (
    <div role="group" aria-label={t("hist.range")} className="flex gap-1 overflow-x-auto">
      {(Object.keys(RANGOS) as RangeId[]).map((r) => (
        <button
          key={r}
          type="button"
          aria-pressed={r === range}
          onClick={() => onRange(r)}
          className={cn(
            "motion-fade h-(--control-h) shrink-0 rounded-control border px-2 text-sm",
            r === range
              ? "border-accent bg-accent-soft font-medium text-fg"
              : "border-border bg-surface text-fg-2 hover:bg-hover",
          )}
        >
          {t(`hist.range.${r}` as MessageKey)}
        </button>
      ))}
    </div>
  );

  let cuerpo;
  if (consulta.isPending) cuerpo = <Skeleton style={{ height: ALTO }} />;
  else if (consulta.isError)
    cuerpo = (
      <ModuleNote
        title={t("panel.loadError")}
        hint={t("state.errorHint")}
        action={<Button onClick={() => void consulta.refetch()}>{t("state.retry")}</Button>}
      />
    );
  else if (!puntos || !datos || !resumen || resumen.n === 0)
    cuerpo = <ModuleNote title={t("hist.empty")} hint={t("hist.emptyHint")} />;
  else {
    cuerpo = (
      <>
        <p className="num flex flex-wrap gap-x-2 text-xs text-fg-2">
          <span>{gran}</span>
          {completitud !== null ? <span>{t("hist.completeness", { pct: Math.round(completitud * 100) })}</span> : null}
          {resumen.gaps > 0 ? <span>{t("hist.gaps", { n: resumen.gaps })}</span> : null}
        </p>
        <LazyChart
          times={datos.times}
          series={datos.series}
          height={96}
          step
          ariaLabel={t("hist.aria", { gran, max: formatNumber(resumen.max ?? 0, 0), gaps: resumen.gaps })}
          formatValue={(v) => formatNumber(v, 1)}
          formatTime={formatoHora}
        />
        <ChartDataTable
          caption={t("hist.title")}
          columns={[
            { key: "ts", label: t("chart.colTime"), format: (v) => formatDateTime(Date.parse(String(v)) / 1000) },
            {
              key: "mean",
              label: t("chart.colMean"),
              format: (v, f) => (isGap(f) ? t("panel.noData") : formatNumber(v as number, 1)),
            },
            {
              key: "max",
              label: t("chart.colMax"),
              format: (v, f) => (isGap(f) ? t("panel.noData") : formatNumber(v as number, 0)),
            },
            { key: "n_valid", label: t("chart.colReadings"), format: (v) => formatNumber(Number(v ?? 0), 0) },
          ]}
          rows={puntos}
        />
      </>
    );
  }
  return (
    <Module title={t("hist.title")} actions={selector} className="min-h-60">
      {cuerpo}
    </Module>
  );
}
