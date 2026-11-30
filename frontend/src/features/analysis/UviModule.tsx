// IUV medido frente al pronóstico oficial por hora (FE-49, SPEC-028 R6 y R7): si la fuente no respondió, la serie oficial
// se omite sin mensaje de error; una fuente alterna se rotula «Pronóstico de respaldo».
import { Sun } from "lucide-react";
import { ChartDataTable } from "../../charts/ChartDataTable";
import { LazyChart } from "../../charts/LazyChart";
import { t } from "../../i18n";
import { ModuleNote } from "../../routes/panel/Module";
import { Module } from "../notifications/parts";
import { RowsSkeleton, Segmented } from "../stats/parts";
import type { UviComparison } from "./api";
import type { useUvi } from "./hooks";
import { dateFrom, dayStart, hourLabel, moment, value } from "./model";
import { Failed } from "./parts";
import { formatDate } from "../../lib/datetime";

const forecastName = (data: UviComparison) =>
  t(data.source?.kind === "fallback" ? "analysis.uvi.fallback" : "analysis.uvi.official");

// Hay pronóstico que mostrar si alguna fuente (oficial o de respaldo) entregó al menos una hora.
const hasForecast = (data: UviComparison) => data.source !== null && data.hours.some((h) => h.forecast !== null);

function seriesOf(data: UviComparison) {
  const measured = {
    label: t("analysis.uvi.measured"),
    values: data.hours.map((h) => h.measured),
    token: "--series-1",
  };
  if (!hasForecast(data)) return [measured];
  return [measured, { label: forecastName(data), values: data.hours.map((h) => h.forecast), token: "--series-2" }];
}

function HourTable({ data }: { data: UviComparison }) {
  const rows = data.hours.map((h) => ({
    hour: hourLabel(h.hour),
    measured: value(h.measured),
    forecast: value(h.forecast),
    difference: value(h.difference),
  }));
  const external = hasForecast(data)
    ? ([
        { key: "forecast", label: forecastName(data) },
        { key: "difference", label: t("analysis.uvi.difference") },
      ] as const)
    : [];
  return (
    <ChartDataTable
      caption={t("analysis.uvi.chart")}
      rows={rows}
      columns={[
        { key: "hour", label: t("analysis.profile.hour") },
        { key: "measured", label: t("analysis.uvi.measured") },
        ...external,
      ]}
    />
  );
}

function Body({ data }: { data: UviComparison }) {
  const external = hasForecast(data);
  const any = external || data.hours.some((h) => h.measured !== null);
  if (!any) return <ModuleNote title={t("analysis.uvi.empty")} hint={t("analysis.uvi.emptyHint")} />;
  const start = dayStart(data.date);
  const series = seriesOf(data);
  const source =
    external && data.source
      ? `${t("analysis.uvi.source", { name: data.source.name, when: moment(data.source.fetched_at) })}. `
      : "";
  return (
    <div className="datum-flash grid gap-2">
      <ul className="flex flex-wrap gap-x-3 gap-y-1 text-xs text-fg-2">
        {series.map((s) => (
          <li key={s.label} className="flex items-center gap-1">
            <span aria-hidden="true" className="h-0.5 w-4" style={{ background: `var(${s.token})` }} />
            {s.label}
          </li>
        ))}
      </ul>
      <LazyChart
        times={data.hours.map((h) => start + h.hour * 3600)}
        series={series}
        height={180}
        ariaLabel={t("analysis.uvi.chart")}
        formatValue={(v) => value(v)}
        formatTime={(s) => hourLabel(Math.round((s - start) / 3600))}
      />
      <HourTable data={data} />
      <p className="text-xs text-fg-3">
        {source}
        {t("analysis.uvi.orientative")}
      </p>
    </div>
  );
}

interface Props {
  query: ReturnType<typeof useUvi>;
  offset: number;
  onOffset: (offset: number) => void;
}

const DAYS = [
  { value: "-1", key: "analysis.uvi.yesterday" },
  { value: "0", key: "analysis.uvi.today" },
  { value: "1", key: "analysis.uvi.tomorrow" },
] as const;

export function UviModule({ query, offset, onOffset }: Props) {
  const body = () => {
    if (query.data) return <Body data={query.data} />;
    if (query.isError) return <Failed onRetry={() => void query.refetch()} />;
    return <RowsSkeleton rows={5} />;
  };
  return (
    <Module
      icon={Sun}
      title={t("analysis.uvi.title")}
      hint={formatDate(dateFrom(offset))}
      action={
        <Segmented
          label={t("analysis.uvi.date")}
          value={String(offset) as (typeof DAYS)[number]["value"]}
          onChange={(v) => onOffset(Number(v))}
          options={DAYS.map((d) => ({ value: d.value, label: t(d.key) }))}
        />
      }
    >
      {body()}
    </Module>
  );
}
