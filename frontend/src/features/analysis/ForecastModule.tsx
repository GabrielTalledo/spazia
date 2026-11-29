// Pronóstico por hora de personas e IUV, siempre rotulado «Referencial, no confiable»; sin historia suficiente se oculta
// y se dice cuánta falta (FE-77, D-31, SPEC-028 R4 y R5). Sin vista equivalente en el MVP: toma sus mini perfiles.
import { CalendarClock } from "lucide-react";
import { ChartDataTable } from "../../charts/ChartDataTable";
import { ReferentialTag } from "../../components/ui/ReferentialTag";
import { t } from "../../i18n";
import { ModuleNote } from "../../routes/panel/Module";
import { Module } from "../notifications/parts";
import { NativeSelect } from "../spaces/NativeSelect";
import { RowsSkeleton } from "../stats/parts";
import type { Forecast } from "./api";
import { HourColumns } from "./HourColumns";
import type { useForecast } from "./hooks";
import { dateFrom, dayLabel, hourLabel, peak, value } from "./model";
import { Failed } from "./parts";

type Point = Forecast["points"][number];
interface SeriesProps {
  title: string;
  data: Forecast;
  token: string;
  digits: number;
  of: (p: Point) => number | null;
}

function Series({ title, data, token, digits, of }: SeriesProps) {
  const top = peak(data.points, of);
  return (
    <div className="grid gap-1">
      <p className="flex items-baseline justify-between gap-2 text-sm font-medium text-fg">
        {title}
        <span className="num text-xs font-normal text-fg-2">
          {top ? t("analysis.forecast.max", { value: value(top.value, null, digits) }) : t("analysis.noData")}
        </span>
      </p>
      <HourColumns
        ariaLabel={`${title}: ${dayLabel(data.date)}`}
        hours={data.points.map((p) => p.hour)}
        values={data.points.map(of)}
        token={token}
      />
    </div>
  );
}

function Table({ data }: { data: Forecast }) {
  const rows = data.points.map((p) => ({
    hour: hourLabel(p.hour),
    people: value(p.occupancy, null, 0),
    level: p.occupancy_level ? t(`analysis.forecast.level.${p.occupancy_level}`) : t("analysis.noData"),
    uv: value(p.uv_index),
  }));
  return (
    <ChartDataTable
      caption={t("analysis.forecast.title")}
      rows={rows}
      columns={[
        { key: "hour", label: t("analysis.profile.hour") },
        { key: "people", label: t("analysis.forecast.occupancy") },
        { key: "level", label: t("analysis.forecast.level") },
        { key: "uv", label: t("analysis.forecast.uv") },
      ]}
    />
  );
}

function Body({ data }: { data: Forecast }) {
  if (!data.available)
    return (
      <ModuleNote
        title={t("analysis.forecast.hidden")}
        hint={t("analysis.forecast.hiddenHint", { days: data.days_with_data, weeks: data.weekday_samples })}
      />
    );
  return (
    <div className="datum-flash grid gap-2">
      <Series
        title={t("analysis.forecast.occupancy")}
        data={data}
        token="--series-1"
        digits={0}
        of={(p) => p.occupancy}
      />
      <Series title={t("analysis.forecast.uv")} data={data} token="--series-2" digits={1} of={(p) => p.uv_index} />
      <Table data={data} />
    </div>
  );
}

interface Props {
  query: ReturnType<typeof useForecast>;
  date: string;
  onDate: (date: string) => void;
}

export function ForecastModule({ query, date, onDate }: Props) {
  const body = () => {
    if (query.data) return <Body data={query.data} />;
    if (query.isError) return <Failed onRetry={() => void query.refetch()} />;
    return <RowsSkeleton rows={5} />;
  };
  return (
    <Module
      icon={CalendarClock}
      title={t("analysis.forecast.title")}
      hint={t("analysis.forecast.hint")}
      action={
        <NativeSelect aria-label={t("analysis.forecast.date")} value={date} onChange={(e) => onDate(e.target.value)}>
          {Array.from({ length: 7 }, (_, i) => dateFrom(i + 1)).map((d) => (
            <option key={d} value={d}>
              {dayLabel(d)}
            </option>
          ))}
        </NativeSelect>
      }
    >
      <ReferentialTag className="self-start" />
      {body()}
    </Module>
  );
}
