// Ocupación actual (FE-45, RF-14, SPEC-008 R5, R6): nivel con icono y palabra, rango, calidad del conteo, anillo sobre aforo y perfil del día;
// sin conteo, «Sin dato» con su edad y su causa (IUI-F1-16).
import { CircleAlert, CircleCheck, OctagonAlert } from "lucide-react";
import { useMemo, type ReactNode } from "react";
import type { OccupancySeries, OccupancyState } from "../../api/endpoints";
import { ChartDataTable } from "../../charts/ChartDataTable";
import { LazyChart } from "../../charts/LazyChart";
import { t, type MessageKey } from "../../i18n";
import { cn } from "../../lib/cn";
import { formatAge, formatClock, formatDateTime, formatNumber } from "./lib/format";
import { completeness, isGap, occupancyChart } from "./lib/occupancy";
import { Module } from "./Module";

interface Props {
  estado: OccupancyState | undefined;
  now: number;
  capacity: number | undefined;
  perfil: OccupancySeries | undefined;
  /** Estado del nodo para explicar la causa del «Sin dato» (IUI-F1-16). */
  nodeOnline?: boolean;
  /** Acciones del encabezado (el selector de rango cuando el módulo absorbe al historial sin conteos). */
  actions?: ReactNode;
  className?: string;
}

const NIVEL = {
  low: { icon: CircleCheck, clase: "bg-ok-bg text-ok-fg" },
  medium: { icon: CircleAlert, clase: "bg-warn-bg text-warn-fg" },
  high: { icon: OctagonAlert, clase: "bg-critical-bg text-critical-fg" },
} as const;

const CALIDAD: Record<string, MessageKey> = {
  ok: "occ.quality.ok",
  low_confidence: "occ.quality.lowConfidence",
  degraded_light: "occ.quality.degradedLight",
  skipped: "occ.quality.skipped",
  fallback: "occ.quality.fallback",
  error: "occ.quality.error",
};

function Anillo({ pct, label }: { pct: number; label: string }) {
  const r = 18;
  const c = 2 * Math.PI * r;
  return (
    <svg role="img" aria-label={label} width="48" height="48" viewBox="0 0 48 48" className="shrink-0">
      <circle cx="24" cy="24" r={r} fill="none" stroke="var(--grid)" strokeWidth="5" />
      <circle
        cx="24"
        cy="24"
        r={r}
        fill="none"
        stroke="var(--series-1)"
        strokeWidth="5"
        strokeDasharray={`${(Math.min(pct, 1) * c).toFixed(1)} ${c.toFixed(1)}`}
        transform="rotate(-90 24 24)"
      />
    </svg>
  );
}

/** Causa del «Sin dato»: nodo sin conexión, conteo vencido o aún sin conteo (IUI-F1-16). */
function causa(estado: OccupancyState | undefined, nodeOnline: boolean | undefined) {
  if (nodeOnline === false) return t("spaces.occ.cause.nodeOffline");
  return estado?.ts ? t("spaces.occ.cause.stale") : t("spaces.occ.cause.noCount");
}

export function OccupancyModule({ estado, now, capacity, perfil, nodeOnline, actions, className }: Props) {
  const puntos = perfil?.points;
  // Un perfil hecho solo de huecos no se dibuja: serían ejes vacíos (H4 de la crítica de F6).
  const conPerfil = (puntos ?? []).some((p) => !isGap(p));
  const grafico = useMemo(() => {
    if (!puntos) return null;
    const { times, values } = occupancyChart(puntos);
    return { times, series: [{ label: t("occ.title"), values, token: "--series-2" }] };
  }, [puntos]);

  const hayConteo = estado !== undefined && estado.count !== null && estado.level !== null;
  const edad = estado?.ts ? Math.max(0, (now - Date.parse(estado.ts)) / 1000) : null;
  const ultimo = puntos?.at(-1);
  const cobertura = ultimo?.n_expected ? (ultimo.n_valid ?? 0) / ultimo.n_expected : completeness(puntos ?? []);
  const calidad = estado?.quality
    ? t("occ.quality", { quality: t(CALIDAD[estado.quality]) })
    : cobertura !== null
      ? t("occ.coverage", { pct: Math.round(cobertura * 100) })
      : null;

  const Icono = estado?.level ? NIVEL[estado.level].icon : CircleCheck;
  return (
    <Module
      title={t("occ.title")}
      actions={actions}
      className={cn(hayConteo || conPerfil ? "min-h-60" : undefined, className)}
    >
      <div
        className={cn(
          "@container grid min-h-0 flex-1 content-center gap-3",
          (hayConteo || conPerfil) && "@lg:grid-cols-[auto_minmax(12rem,1fr)] @lg:items-center",
        )}
      >
        {hayConteo && estado.level ? (
          <div className="flex items-center gap-3">
            {capacity ? (
              <Anillo
                pct={(estado.count ?? 0) / capacity}
                label={t("occ.ring", { pct: Math.round(((estado.count ?? 0) / capacity) * 100), capacity })}
              />
            ) : null}
            <div className="flex min-w-0 flex-col gap-1">
              <div className="flex flex-wrap items-center gap-2">
                <span
                  className={cn(
                    "inline-flex h-(--chip-h) items-center gap-1 rounded-chip px-2 text-sm font-medium",
                    NIVEL[estado.level].clase,
                  )}
                >
                  <Icono size={14} aria-hidden="true" />
                  {t(`occ.level.${estado.level}`)}
                </span>
                <span className="num text-figure leading-tight font-semibold">
                  {t("occ.people", { n: formatNumber(estado.count ?? 0, 0) })}
                </span>
              </div>
              <p className="num text-sm text-fg-2">
                {typeof estado.count_low === "number" && typeof estado.count_high === "number"
                  ? t("occ.range", { low: formatNumber(estado.count_low, 0), high: formatNumber(estado.count_high, 0) })
                  : null}
              </p>
              <p className="text-xs text-fg-2">
                {calidad}
                {edad !== null ? ` · ${formatAge(edad)}` : ""}
              </p>
            </div>
          </div>
        ) : (
          <div className="flex flex-col gap-0.5 rounded-card border border-dashed border-nodata bg-nodata-bg p-2">
            <span className="text-base font-semibold text-nodata-fg">{t("panel.noData")}</span>
            <span className="text-xs text-fg-2">
              {edad !== null ? t("panel.lastData", { age: formatAge(edad) }) : t("occ.noData")}
            </span>
            <span className="text-xs text-fg-2">{causa(estado, nodeOnline)}</span>
            {!conPerfil && actions ? <span className="text-xs text-fg-2">{t("occ.emptyDay")}</span> : null}
          </div>
        )}
        {grafico && conPerfil ? (
          <LazyChart
            times={grafico.times}
            series={grafico.series}
            height={72}
            step
            ariaLabel={t("occ.profile")}
            formatValue={(v) => t("occ.people", { n: formatNumber(v, 0) })}
            formatTime={formatClock}
          />
        ) : null}
      </div>
      {grafico && puntos && conPerfil ? (
        <ChartDataTable
          caption={t("occ.profile")}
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
          ]}
          rows={puntos}
        />
      ) : null}
    </Module>
  );
}
