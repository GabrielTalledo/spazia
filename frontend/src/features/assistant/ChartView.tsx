// Gráfico de una respuesta (T-19, FE-110 R3): dibuja los cinco tipos de `chart-spec.v1` con tokens y texto plano (nada
// de HTML del modelo), con las unidades a la vista y siempre los datos en tabla; solo contiene valores de las herramientas.
import { BarList } from "../../charts/BarList";
import { ChartDataTable } from "../../charts/ChartDataTable";
import { LazyChart } from "../../charts/LazyChart";
import { t } from "../../i18n";
import type { ChartSpec } from "./api";
import { ChartHeat } from "./ChartHeat";
import { ChartLegend, seriesToken } from "./ChartLegend";
import { chartKind, chartRows, hasValues, type ChartRow } from "./chartModel";
import { ChartPlot } from "./ChartPlot";
import { clock, count, dayOf, moment } from "./present";

export function ChartView({ spec }: { spec: ChartSpec }) {
  const rows = chartRows(spec);
  const kind = chartKind(spec);
  const unit = spec.y_unit ? ` ${spec.y_unit}` : "";
  const show = (value: number | null) => (value === null ? count(null) : `${count(value)}${unit}`);
  const span = (rows.at(-1)?.time ?? 0) - (rows[0]?.time ?? 0);
  const iso = (seconds: number) => new Date(seconds * 1000).toISOString();
  const instant = (seconds: number) => (span > 86_400 ? moment(iso(seconds)) : clock(iso(seconds)));
  const axisX = (row: ChartRow) =>
    row.time === null ? row.x : span > 2 * 86_400 ? dayOf(iso(row.time)) : instant(row.time);
  const columns = [
    { key: "x", label: spec.x_label || t("assistant.chart.x") },
    ...spec.series.map((s, i) => ({ key: `s${i}`, label: s.name })),
  ];
  const tableRows = rows.map((row) =>
    Object.fromEntries([["x", row.x], ...row.values.map((v, i) => [`s${i}`, show(v)])]),
  );
  const axisY = [spec.y_label, spec.y_unit ? `(${spec.y_unit})` : ""].filter(Boolean).join(" ");
  return (
    <figure className="grid min-w-0 gap-2 rounded-card border border-border bg-surface p-(--pad-card)">
      <figcaption className="text-sm font-medium text-fg">
        {spec.title}
        {axisY ? <span className="ml-2 font-normal text-fg-3">{axisY}</span> : null}
      </figcaption>
      {!hasValues(rows) ? (
        <p className="text-sm text-fg-3">{t("assistant.chart.empty")}</p>
      ) : kind === "line" ? (
        <>
          <LazyChart
            times={rows.map((r) => r.time ?? 0)}
            series={spec.series.map((s, i) => ({
              label: s.name,
              values: rows.map((r) => r.values[i] ?? null),
              token: seriesToken(i),
            }))}
            height={180}
            ariaLabel={spec.title}
            formatValue={(v) => show(v)}
            formatTime={instant}
          />
          <ChartLegend names={spec.series.map((s) => s.name)} />
        </>
      ) : kind === "bars" ? (
        <BarList
          ariaLabel={spec.title}
          items={rows.map((r, i) => ({
            key: `${i}`,
            label: r.x,
            value: r.values[0] ?? null,
            display: show(r.values[0] ?? null),
          }))}
        />
      ) : kind === "heatmap" ? (
        <ChartHeat spec={spec} rows={rows} show={show} />
      ) : (
        <ChartPlot spec={spec} rows={rows} show={show} axisX={axisX} />
      )}
      <ChartDataTable caption={spec.title} columns={columns} rows={tableRows} />
    </figure>
  );
}
