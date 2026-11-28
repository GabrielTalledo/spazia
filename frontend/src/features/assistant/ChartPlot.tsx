// Lienzo SVG para líneas, áreas, barras agrupadas y dispersión de una respuesta (FE-110 R3): solo tokens y texto plano,
// huecos como huecos, lectura con puntero o flechas en una región viva y leyenda que oculta series.
import { useEffect, useId, useRef, useState, type KeyboardEvent, type PointerEvent } from "react";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { formatNumber } from "../../routes/panel/lib/format";
import type { ChartSpec } from "./api";
import type { ChartRow } from "./chartModel";
import { ChartLegend, seriesColor } from "./ChartLegend";
import {
  areaPath,
  labelled,
  linePath,
  MARGIN,
  marker,
  nearest,
  niceScale,
  segments,
  xOf,
  xPositions,
} from "./plotModel";

const HEIGHT = 200;

interface Props {
  spec: ChartSpec;
  rows: ChartRow[];
  show: (value: number | null) => string;
  axisX: (row: ChartRow) => string;
}

function useWidth() {
  const ref = useRef<HTMLDivElement>(null);
  const [width, setWidth] = useState(480);
  useEffect(() => {
    const node = ref.current;
    if (!node) return;
    const observer = new ResizeObserver(() => setWidth(Math.max(200, node.clientWidth)));
    observer.observe(node);
    return () => observer.disconnect();
  }, []);
  return [ref, width] as const;
}

export function ChartPlot({ spec, rows, show, axisX }: Props) {
  const [ref, width] = useWidth();
  const [hidden, setHidden] = useState<ReadonlySet<number>>(new Set());
  const [active, setActive] = useState<number | null>(null);
  const readId = useId();
  const bars = spec.chart_type === "bar";
  const area = spec.chart_type === "area";
  const visible = spec.series.map((_, i) => i).filter((i) => !hidden.has(i));
  const scale = niceScale(
    rows.flatMap((r) => visible.flatMap((i) => r.values[i] ?? [])),
    bars || area,
  );
  const bottom = HEIGHT - MARGIN.bottom;
  const y = (v: number) => bottom - ((v - scale.min) / (scale.max - scale.min)) * (bottom - MARGIN.top);
  // Eje X numérico (dispersión o línea por número): marcas redondas en vez de los valores de cada punto.
  const xDomain =
    !bars && spec.x_kind === "number" && rows.length > 1 && rows.every((r) => r.at !== null)
      ? niceScale(
          rows.map((r) => r.at!),
          false,
        )
      : undefined;
  const xs = xPositions(rows, width, bars, xDomain);
  const band = (width - MARGIN.left - MARGIN.right) / Math.max(1, rows.length);
  const barWidth = Math.max(1, Math.min(28, (band * 0.8) / Math.max(1, visible.length)));
  const longest = Math.max(1, ...rows.map((r) => axisX(r).length));
  const index = active !== null && active < rows.length ? active : null;
  const reading =
    index === null
      ? ""
      : t("assistant.chart.read", {
          x: rows[index]!.x,
          values: visible.map((i) => `${spec.series[i]!.name} ${show(rows[index]!.values[i] ?? null)}`).join("; "),
        });

  const onKey = (e: KeyboardEvent) => {
    const last = rows.length - 1;
    const next: Record<string, number> = {
      ArrowRight: Math.min(last, (index ?? -1) + 1),
      ArrowLeft: Math.max(0, (index ?? rows.length) - 1),
      Home: 0,
      End: last,
    };
    if (e.key === "Escape") return setActive(null);
    if (!(e.key in next)) return;
    e.preventDefault();
    setActive(next[e.key]!);
  };
  const onPointer = (e: PointerEvent<SVGSVGElement>) =>
    setActive(nearest(xs, e.clientX - e.currentTarget.getBoundingClientRect().left));

  return (
    <div className="grid min-w-0 gap-1">
      <div
        ref={ref}
        role="group"
        aria-label={t("assistant.chart.plot", { title: spec.title })}
        aria-describedby={readId}
        tabIndex={0}
        onKeyDown={onKey}
        onBlur={() => setActive(null)}
        className="w-full min-w-0 overflow-hidden rounded-inner focus-visible:outline-2 focus-visible:outline-offset-2 focus-visible:outline-accent"
      >
        <svg
          aria-hidden="true"
          width={width}
          height={HEIGHT}
          viewBox={`0 0 ${width} ${HEIGHT}`}
          onPointerMove={onPointer}
          onPointerLeave={() => setActive(null)}
          className="num block touch-pan-y text-xs"
          data-chart={spec.chart_type}
        >
          {scale.ticks.map((tick) => (
            <g key={tick}>
              <line x1={MARGIN.left} x2={width - MARGIN.right} y1={y(tick)} y2={y(tick)} className="stroke-(--grid)" />
              <text x={MARGIN.left - 6} y={y(tick) + 4} textAnchor="end" className="fill-fg-3">
                {formatNumber(tick, Number.isInteger(tick) ? 0 : 2)}
              </text>
            </g>
          ))}
          {index === null ? null : bars ? (
            <rect
              x={xs[index]! - band / 2}
              y={MARGIN.top}
              width={band}
              height={bottom - MARGIN.top}
              className="fill-sunken"
            />
          ) : (
            <line x1={xs[index]} x2={xs[index]} y1={MARGIN.top} y2={bottom} className="stroke-border-strong" />
          )}
          {visible.map((i, slot) => {
            const values = rows.map((r) => r.values[i] ?? null);
            const color = seriesColor(i);
            if (bars)
              return (
                <g key={i} data-series={i} style={{ fill: color }}>
                  {values.map((v, r) =>
                    v === null ? null : (
                      <rect
                        key={r}
                        x={xs[r]! - (barWidth * visible.length) / 2 + slot * barWidth}
                        y={Math.min(y(v), y(0))}
                        width={Math.max(1, barWidth - 1)}
                        height={Math.abs(y(v) - y(0))}
                      />
                    ),
                  )}
                </g>
              );
            const parts = segments(values, xs, y);
            const dots = spec.chart_type === "scatter" ? parts.flat() : parts.filter((p) => p.length === 1).flat();
            return (
              <g key={i} data-series={i}>
                {spec.chart_type === "scatter"
                  ? null
                  : parts.map((p, n) => (
                      <g key={n}>
                        {area ? <path d={areaPath(p, y(0))} style={{ fill: color }} fillOpacity={0.18} /> : null}
                        <path
                          d={linePath(p)}
                          fill="none"
                          strokeWidth={1.5}
                          strokeDasharray={i % 2 ? "5 3" : undefined}
                          style={{ stroke: color }}
                        />
                      </g>
                    ))}
                {dots.map(([px, py], n) => (
                  <path key={n} d={marker(i, px, py)} style={{ fill: color }} />
                ))}
                {index !== null && values[index] !== null ? (
                  <path
                    d={marker(i, xs[index]!, y(values[index]!), 5)}
                    className="stroke-surface"
                    style={{ fill: color }}
                  />
                ) : null}
              </g>
            );
          })}
          {xDomain
            ? xDomain.ticks.map((tick, i) => {
                const last = i === xDomain.ticks.length - 1;
                return (
                  <text
                    key={tick}
                    x={xOf(tick, width, xDomain)}
                    y={HEIGHT - 6}
                    textAnchor={i === 0 ? "start" : last ? "end" : "middle"}
                    className="fill-fg-3"
                  >
                    {formatNumber(tick, Number.isInteger(tick) ? 0 : 2)}
                  </text>
                );
              })
            : null}
          {(xDomain ? [] : labelled(xs, longest * 7 + 12)).map((r) => {
            const half = (axisX(rows[r]!).length * 7) / 2;
            const anchor = xs[r]! - half < 0 ? "start" : xs[r]! + half > width ? "end" : "middle";
            return (
              <text key={r} x={xs[r]} y={HEIGHT - 6} textAnchor={anchor} className="fill-fg-3">
                {axisX(rows[r]!)}
              </text>
            );
          })}
        </svg>
      </div>
      {spec.x_label ? <p className="text-center text-xs text-fg-3">{spec.x_label}</p> : null}
      <p id={readId} aria-live="polite" className={cn("num min-h-4 text-xs", reading ? "text-fg" : "text-fg-3")}>
        {reading || t("assistant.chart.keys")}
      </p>
      <ChartLegend
        names={spec.series.map((s) => s.name)}
        hidden={hidden}
        onToggle={(i) =>
          setHidden((current) => {
            const next = new Set(current);
            if (!next.delete(i)) next.add(i);
            return next.size === spec.series.length ? current : next;
          })
        }
      />
    </div>
  );
}
