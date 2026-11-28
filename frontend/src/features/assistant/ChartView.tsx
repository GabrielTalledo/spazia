// Gráfico de una respuesta (T-19, FE-74): usa los mismos componentes de gráficos del resto de la plataforma y ofrece
// siempre los datos en tabla; solo contiene valores de las herramientas.
import { BarList } from "../../charts/BarList";
import { ChartDataTable } from "../../charts/ChartDataTable";
import { LazyChart } from "../../charts/LazyChart";
import { t } from "../../i18n";
import type { ChartSpec } from "./api";
import { chartKind, chartRows } from "./chartModel";
import { clock, count, moment } from "./present";

const SERIES_TOKENS = 6;

export function ChartView({ spec }: { spec: ChartSpec }) {
  const rows = chartRows(spec);
  const kind = chartKind(spec);
  const unit = spec.y_unit ? ` ${spec.y_unit}` : "";
  const show = (value: number | null) => (value === null ? count(null) : `${count(value)}${unit}`);
  const columns = [
    { key: "x", label: spec.x_label ?? t("assistant.chart.x") },
    ...spec.series.map((s, i) => ({ key: `s${i}`, label: s.name })),
  ];
  const tableRows = rows.map((row) =>
    Object.fromEntries([["x", row.x], ...row.values.map((v, i) => [`s${i}`, show(v)])]),
  );
  return (
    <figure className="grid min-w-0 gap-2 rounded-card border border-border bg-surface p-(--pad-card)">
      <figcaption className="text-sm font-medium text-fg">
        {spec.title}
        {spec.y_label ? <span className="ml-2 font-normal text-fg-3">{spec.y_label}</span> : null}
      </figcaption>
      {kind === "line" ? (
        <>
          <LazyChart
            times={rows.map((r) => r.time ?? 0)}
            series={spec.series.map((s, i) => ({
              label: s.name,
              values: rows.map((r) => r.values[i] ?? null),
              token: `--series-${(i % SERIES_TOKENS) + 1}`,
            }))}
            height={180}
            ariaLabel={spec.title}
            formatValue={(v) => show(v)}
            formatTime={(s) => {
              const iso = new Date(s * 1000).toISOString();
              const span = (rows.at(-1)?.time ?? 0) - (rows[0]?.time ?? 0);
              return span > 86_400 ? moment(iso) : clock(iso);
            }}
          />
          {spec.series.length > 1 ? (
            <ul className="flex flex-wrap gap-3 text-xs text-fg-2">
              {spec.series.map((s, i) => (
                <li key={s.name} className="flex items-center gap-1">
                  <span
                    aria-hidden="true"
                    className="size-2 rounded-full"
                    style={{ background: `var(--series-${(i % SERIES_TOKENS) + 1})` }}
                  />
                  {s.name}
                </li>
              ))}
            </ul>
          ) : null}
        </>
      ) : null}
      {kind === "bars" ? (
        <BarList
          ariaLabel={spec.title}
          items={rows.map((r, i) => ({
            key: `${i}`,
            label: r.x,
            value: r.values[0] ?? null,
            display: show(r.values[0] ?? null),
          }))}
        />
      ) : null}
      <ChartDataTable caption={spec.title} columns={columns} rows={tableRows} />
    </figure>
  );
}
