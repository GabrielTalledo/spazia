// Gráfico pequeño de una métrica del nodo (FE-101, CP-18; SPEC-009 R10, R11): uPlot cargado solo con esta ruta,
// huecos como corte nunca como cero (INV-03), umbral de aviso y tabla accesible.
import { useEffect, useRef, useState } from "react";
import { timeAxisValues } from "../../charts/axes";
import { cn } from "../../lib/cn";
import { t, type Key } from "../../i18n";
import type { Metric, NodeMetricSeries } from "./api";
import { formatTime } from "./model";
import { useDateTimeFormat } from "../../lib/datetime";

interface Threshold {
  value: number;
  label: string;
  strong?: boolean;
}

/** Umbrales de FE-101: SoC 70 y 80 °C (DLT-009, 03 L818); el resto son SUPUESTO con pregunta abierta (SPEC-009 §2). */
function thresholds(metric: Metric): Threshold[] {
  const aviso = (v: number, u: string): Threshold[] => [{ value: v, label: t("devices.tel.threshold.warn", { v, u }) }];
  const mapa: Partial<Record<Metric, Threshold[]>> = {
    soc_temp_c: [
      { value: 70, label: t("devices.tel.threshold.warn", { v: 70, u: "°C" }) },
      { value: 80, label: t("devices.tel.threshold.limit", { v: 80 }), strong: true },
    ],
    queue_depth: aviso(1000, ""),
    disk_pct: aviso(85, "%"),
    cpu_pct: aviso(90, "%"),
    mem_pct: aviso(90, "%"),
    valid_capture_ratio: aviso(80, "%"),
  };
  return mapa[metric] ?? [];
}

const UNIT: Record<Metric, Key> = {
  cpu_pct: "devices.tel.unit.pct",
  mem_pct: "devices.tel.unit.pct",
  disk_pct: "devices.tel.unit.pct",
  soc_temp_c: "devices.tel.unit.c",
  queue_depth: "devices.tel.unit.count",
  inference_p95_ms: "devices.tel.unit.ms",
  valid_capture_ratio: "devices.tel.unit.ratio",
};

const escala = (metric: Metric, v: number | null) =>
  v === null ? null : metric === "valid_capture_ratio" ? v * 100 : v;
const fmt = (v: number | null) => (v === null ? "—" : v.toLocaleString("es-PE", { maximumFractionDigits: 1 }));

/** Cambia cuando el tema o las preferencias cambian los colores: obliga a repintar el lienzo. */
function useThemeTick(): number {
  const [tick, setTick] = useState(0);
  useEffect(() => {
    const obs = new MutationObserver(() => setTick((n) => n + 1));
    obs.observe(document.documentElement, { attributes: true });
    return () => obs.disconnect();
  }, []);
  return tick;
}

function Canvas({ metric, serie, label }: { metric: Metric; serie: NodeMetricSeries; label: string }) {
  const caja = useRef<HTMLDivElement>(null);
  const tema = useThemeTick();
  const formatos = useDateTimeFormat();
  useEffect(() => {
    const host = caja.current;
    if (!host) return;
    let vivo = true;
    let destruir = () => {};
    void Promise.all([import("uplot"), import("uplot/dist/uPlot.min.css")]).then(([{ default: UPlot }]) => {
      if (!vivo || !host) return;
      const css = getComputedStyle(document.documentElement);
      const color = (v: string) => css.getPropertyValue(v).trim() || "currentColor";
      const lineas = thresholds(metric);
      const datos: [number[], (number | null)[]] = [
        serie.points.map((p) => new Date(p.ts).getTime() / 1000),
        serie.points.map((p) => (p.n === 0 ? null : escala(metric, p.mean))),
      ];
      const porcentaje = metric.endsWith("_pct") || metric === "valid_capture_ratio";
      const grafico = new UPlot(
        {
          width: Math.max(120, host.clientWidth),
          height: 136,
          legend: { show: false },
          cursor: { drag: { x: false, y: false } },
          scales: {
            x: { time: true },
            y: {
              range: (_u, min, max) => {
                const tope = Math.max(max ?? 0, ...lineas.map((l) => l.value * (l.strong ? 1.2 : 1.05)));
                return [porcentaje ? 0 : Math.min(0, min ?? 0), porcentaje ? Math.max(100, tope) : tope || 1];
              },
            },
          },
          axes: [
            {
              stroke: color("--fg-3"),
              grid: { stroke: color("--border"), width: 1 },
              ticks: { show: false },
              size: 28,
              space: 80,
              values: timeAxisValues,
            },
            {
              stroke: color("--fg-3"),
              grid: { stroke: color("--border"), width: 1 },
              ticks: { show: false },
              size: 36,
            },
          ],
          series: [{}, { stroke: color("--series-1"), width: 1.5, spanGaps: false, points: { show: false } }],
          hooks: {
            draw: [
              (u) => {
                const ctx = u.ctx;
                ctx.save();
                ctx.setLineDash([4, 3]);
                ctx.lineWidth = 1;
                ctx.font = "11px sans-serif";
                for (const l of lineas) {
                  const y = Math.round(u.valToPos(l.value, "y", true));
                  ctx.strokeStyle = color(l.strong ? "--critical" : "--warn");
                  ctx.beginPath();
                  ctx.moveTo(u.bbox.left, y);
                  ctx.lineTo(u.bbox.left + u.bbox.width, y);
                  ctx.stroke();
                  ctx.fillStyle = color("--fg-2");
                  // Cada rótulo va pegado a su línea y del lado contrario a la otra: el aviso debajo del suyo y el límite encima del suyo.
                  ctx.textAlign = l.strong ? "right" : "left";
                  ctx.textBaseline = l.strong ? "bottom" : "top";
                  ctx.fillText(
                    l.label,
                    l.strong ? u.bbox.left + u.bbox.width - 4 : u.bbox.left + 4,
                    l.strong ? y - 3 : y + 3,
                  );
                }
                ctx.restore();
              },
            ],
          },
        },
        datos,
        host,
      );
      const medir = new ResizeObserver(() => grafico.setSize({ width: Math.max(120, host.clientWidth), height: 136 }));
      medir.observe(host);
      destruir = () => {
        medir.disconnect();
        grafico.destroy();
      };
    });
    return () => {
      vivo = false;
      destruir();
    };
  }, [metric, serie, tema, formatos]);
  return <div ref={caja} role="img" aria-label={label} className="h-34 w-full" />;
}

interface Props {
  metric: Metric;
  serie: NodeMetricSeries;
}

export function TelemetryChart({ metric, serie }: Props) {
  const [tabla, setTabla] = useState(false);
  const nombre = t(`devices.tel.${metric}` as Key);
  const unidad = t(UNIT[metric]);
  const validos = serie.points.filter((p) => p.n > 0 && p.mean !== null);
  const huecos = serie.points.length - validos.length;
  const ultimo = validos.length ? escala(metric, validos[validos.length - 1].mean) : null;
  const min = validos.length ? Math.min(...validos.map((p) => escala(metric, p.min ?? p.mean) ?? 0)) : null;
  const max = validos.length ? Math.max(...validos.map((p) => escala(metric, p.max ?? p.mean) ?? 0)) : null;
  return (
    <section
      data-testid={`chart-${metric}`}
      data-gaps={huecos}
      aria-label={nombre}
      className={cn("flex min-w-0 flex-col gap-1 rounded-card border border-border bg-surface p-2")}
    >
      <div className="flex flex-wrap items-baseline justify-between gap-x-2">
        <h4 className="text-sm font-medium text-fg">{nombre}</h4>
        <p className="num text-sm text-fg">
          {fmt(ultimo)} <span className="text-fg-2">{unidad}</span>
        </p>
      </div>
      {validos.length === 0 ? (
        <p className="flex h-30 items-center text-sm text-fg-2">{t("devices.tel.noData")}</p>
      ) : (
        <Canvas metric={metric} serie={serie} label={t("devices.tel.chartLabel", { metric: nombre })} />
      )}
      <p className="num flex flex-wrap justify-between gap-x-2 text-xs text-fg-2">
        <span>{t("devices.tel.minmax", { min: fmt(min), max: fmt(max) })}</span>
        <span>{t(`devices.tel.bucket.${serie.bucket_s}` as Key)}</span>
        {huecos > 0 ? <span>{t("devices.tel.gaps", { n: huecos })}</span> : null}
      </p>
      <button
        type="button"
        aria-expanded={tabla}
        onClick={() => setTabla((v) => !v)}
        className="min-h-6 self-start text-xs font-medium text-accent underline underline-offset-2"
      >
        {t(tabla ? "devices.tel.hideData" : "devices.tel.viewData")}
      </button>
      {tabla ? (
        <div className="max-h-48 overflow-auto">
          <table className="w-full text-xs">
            <caption className="sr-only">{t("devices.tel.tableCaption", { metric: nombre })}</caption>
            <thead className="text-left text-fg-2">
              <tr>
                <th scope="col">{t("devices.tel.colTime")}</th>
                <th scope="col">{t("devices.tel.colMean")}</th>
                <th scope="col">{t("devices.tel.colMin")}</th>
                <th scope="col">{t("devices.tel.colMax")}</th>
              </tr>
            </thead>
            <tbody className="num">
              {serie.points.map((p) => (
                <tr key={p.ts}>
                  <th scope="row" className="text-left font-normal">
                    {formatTime(p.ts)}
                  </th>
                  <td>{p.n === 0 ? "—" : fmt(escala(metric, p.mean))}</td>
                  <td>{p.n === 0 ? "—" : fmt(escala(metric, p.min))}</td>
                  <td>{p.n === 0 ? "—" : fmt(escala(metric, p.max))}</td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      ) : null}
    </section>
  );
}
