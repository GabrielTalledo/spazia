// Mapa de calor de una respuesta (FE-110 R3): las horas del día usan el mapa del catálogo (FE-76); otras categorías se
// dibujan como rejilla con rótulos completos y la cifra en cada celda. «Sin dato» nunca se pinta como cero (INV-03).
import { Heatmap, heatFill } from "../../charts/Heatmap";
import { t } from "../../i18n";
import type { ChartSpec } from "./api";
import { heatScale, hourGrid, type ChartRow } from "./chartModel";
import { hourLabel } from "./present";

interface Props {
  spec: ChartSpec;
  rows: ChartRow[];
  show: (value: number | null) => string;
}

export function ChartHeat({ spec, rows, show }: Props) {
  const intensity = heatScale(rows.flatMap((r) => r.values));
  const grid = hourGrid(spec);
  if (grid) {
    let peak: { row: number; hour: number } | null = null;
    grid.rows.forEach((values, row) =>
      values.forEach((v, hour) => {
        if (v !== null && (peak === null || v > grid.rows[peak.row]![peak.hour]!)) peak = { row, hour };
      }),
    );
    return (
      // `min-w-0`: dentro de la rejilla de la figura el mapa se desplaza por dentro y su leyenda no se corta.
      <div className="min-w-0">
        <Heatmap
          hours={grid.hours}
          rows={grid.rows}
          rowLabels={grid.short}
          rowTitles={grid.names}
          intensity={intensity}
          peak={peak}
          ariaLabel={t("assistant.chart.plot", { title: spec.title })}
          describe={(row, hour, value) =>
            t("assistant.chart.read", { x: `${grid.names[row]}, ${hourLabel(hour)}`, values: show(value) })
          }
          legend={{
            low: t("assistant.chart.low"),
            high: t("assistant.chart.high"),
            noData: t("assistant.data.missing"),
          }}
        />
      </div>
    );
  }
  return (
    <div
      role="group"
      aria-label={t("assistant.chart.plot", { title: spec.title })}
      tabIndex={0}
      className="max-h-80 overflow-auto rounded-inner p-1 focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-accent"
    >
      <table className="w-full border-separate border-spacing-0.5 text-xs" data-chart="heatmap">
        <thead>
          <tr>
            <td />
            {rows.map((r, i) => (
              <th key={i} scope="col" className="px-1 font-normal whitespace-nowrap text-fg-3">
                {r.x}
              </th>
            ))}
          </tr>
        </thead>
        <tbody>
          {spec.series.map((s, row) => (
            <tr key={row}>
              <th scope="row" className="pr-2 text-left font-normal whitespace-nowrap text-fg-2">
                {s.name}
              </th>
              {rows.map((r, i) => {
                const v = r.values[row] ?? null;
                return (
                  <td
                    key={i}
                    className={
                      v === null
                        ? "rounded-chip border border-dashed border-border-strong bg-sunken p-1 text-center text-fg-3"
                        : "rounded-chip p-1 text-center"
                    }
                    style={v === null ? undefined : { background: heatFill(intensity(v)) }}
                  >
                    <span className="num inline-block rounded-chip bg-surface px-1 whitespace-nowrap">{show(v)}</span>
                  </td>
                );
              })}
            </tr>
          ))}
        </tbody>
      </table>
    </div>
  );
}
