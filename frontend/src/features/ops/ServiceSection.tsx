// Salud del servicio (FE-92, FE-97, D-19): indicadores en vivo, objetivos de servicio con su veredicto y alarmas ordenadas.
// Base: MetricCard de la vista de estado del MVP (cifra, criterio, veredicto con icono y texto), DLT-029.
import { useQuery } from "@tanstack/react-query";
import { Activity, BellRing, CircleCheck, CircleHelp, CircleX, Gauge, Radio, ShieldCheck } from "lucide-react";
import type { LucideIcon } from "lucide-react";
import { Badge } from "../../components/ui/Badge";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { cn } from "../../lib/cn";
import { getFleetHealth } from "../devices/fleetApi";
import { Module } from "../notifications/parts";
import type { PlatformHealth, SloStatus } from "./api";
import {
  alarmKey,
  alarmState,
  dateTime,
  num,
  PROBE,
  SLO_NAME,
  sloTarget,
  sloTone,
  sloValue,
  sloVerdict,
  sortAlarms,
} from "./model";

function Tile({
  icon: Icono,
  label,
  hint,
  value,
  unit,
}: {
  icon: LucideIcon;
  label: string;
  hint: string;
  value: string | null;
  unit?: string;
}) {
  return (
    <li className="flex min-w-0 flex-col gap-1 rounded-card border border-border bg-surface p-(--pad-card) shadow-card">
      <span className="flex items-center gap-1.5 text-xs text-fg-2">
        <Icono size={14} aria-hidden="true" className="shrink-0 text-accent" />
        <span className="truncate">{label}</span>
      </span>
      <span className="num text-title font-semibold text-fg">
        {value ?? <span className="text-fg-3">{t("ops.metric.none")}</span>}
        {value && unit ? <span className="ml-1 text-sm font-normal text-fg-2">{unit}</span> : null}
      </span>
      <span className="truncate text-xs text-fg-3">{hint}</span>
    </li>
  );
}

const VERDICT_ICON = { ok: CircleCheck, critical: CircleX, nodata: CircleHelp } as const;

function SloCard({ slo }: { slo: SloStatus }) {
  const tono = sloTone(slo.met);
  const Icono = VERDICT_ICON[tono as keyof typeof VERDICT_ICON];
  const nombre = SLO_NAME[slo.code];
  const valor = sloValue(slo);
  return (
    <li
      className={cn(
        "flex min-w-0 flex-col gap-1 rounded-card border bg-surface p-(--pad-card) transition-colors duration-(--dur-base) ease-spazia motion-reduce:transition-none",
        tono === "critical" ? "border-critical" : "border-border",
      )}
    >
      <div className="flex items-start justify-between gap-2">
        <h3 className="text-sm font-medium text-fg">{nombre ? t(nombre) : slo.name}</h3>
        <Badge tone={tono} dot={false}>
          <Icono size={12} aria-hidden="true" />
          {t(sloVerdict(slo.met))}
        </Badge>
      </div>
      <p className="num text-title font-semibold text-fg">
        {valor ?? <span className="text-fg-3">{t("ops.metric.none")}</span>}
      </p>
      <p className="text-xs text-fg-2">{sloTarget(slo)}</p>
      <p className="text-xs text-fg-3">{t("ops.slo.window", { window: slo.window })}</p>
    </li>
  );
}

export function ServiceSection({ data, failed }: { data: PlatformHealth | undefined; failed?: boolean }) {
  // Sin la cifra de la plataforma, los nodos en línea salen de la misma lectura que «Flota» (comparte su caché).
  const sinNodos = data !== undefined && data.metrics.nodes_online === null;
  const flota = useQuery({
    queryKey: ["devices", "fleet-health"],
    queryFn: ({ signal }) => getFleetHealth({ signal }),
    enabled: sinNodos,
  }).data;
  if (!data && failed)
    return (
      <p role="alert" className="text-sm text-critical-fg">
        {t("ops.service.error")}
      </p>
    );
  if (!data)
    return (
      <div className="grid gap-(--gap)">
        <Skeleton className="h-24" />
        <Skeleton className="h-40" />
      </div>
    );
  const m = data.metrics;
  const sonda = PROBE[data.probe.status];
  const sonando = data.alarms.filter((a) => a.state === "alarm").length;
  const lag = m.ingest_lag_p95_s;
  const nodosEnLinea = m.nodes_online ?? flota?.online ?? null;
  const nodosTotal = m.nodes_online === null && flota ? flota.total : m.nodes_total;
  return (
    <div className="grid min-w-0 content-start gap-(--gap)">
      <ul aria-label={t("ops.metrics.label")} className="grid grid-cols-2 gap-(--gap) lg:grid-cols-3">
        <Tile
          icon={Activity}
          label={t("ops.metric.api")}
          hint={t("ops.metric.apiHint")}
          value={m.api_p95_ms === null ? null : num(m.api_p95_ms, 0)}
          unit="ms"
        />
        <Tile
          icon={Gauge}
          label={t("ops.metric.errors")}
          hint={t("ops.metric.errorsHint")}
          value={m.error_rate_5xx === null ? null : num(m.error_rate_5xx * 100, 2)}
          unit="%"
        />
        <Tile
          icon={Radio}
          label={t("ops.metric.lag")}
          hint={t("ops.metric.lagHint")}
          value={lag === null ? null : num(lag, 1)}
          unit="s"
        />
        <Tile
          icon={ShieldCheck}
          label={t("ops.metric.nodes")}
          hint={nodosTotal === null ? t("ops.metric.none") : t("ops.metric.nodesOf", { total: nodosTotal })}
          value={nodosEnLinea === null ? null : num(nodosEnLinea, 0)}
        />
        <Tile
          icon={BellRing}
          label={t("ops.metric.outbox")}
          hint={t("ops.metric.outboxHint")}
          value={m.outbox_pending === null ? null : num(m.outbox_pending, 0)}
        />
        <li className="flex min-w-0 flex-col gap-1 rounded-card border border-border bg-surface p-(--pad-card) shadow-card">
          <span className="text-xs text-fg-2">{t("ops.probe.label")}</span>
          <Badge tone={sonda.tone} className="self-start">
            {t(sonda.key)}
          </Badge>
          <span className="text-xs text-fg-3">
            {data.probe.last_ok_at
              ? t("ops.probe.last", { time: dateTime(data.probe.last_ok_at) ?? "" })
              : t("ops.probe.never")}
          </span>
        </li>
      </ul>
      <Module title={t("ops.slo.title")} hint={t("ops.slo.hint")} icon={ShieldCheck}>
        {data.slos.length === 0 ? (
          <p className="text-sm text-fg-2">{t("ops.slo.none")}</p>
        ) : (
          <ul className="grid gap-(--gap) sm:grid-cols-2">
            {data.slos.map((s) => (
              <SloCard key={s.code} slo={s} />
            ))}
          </ul>
        )}
      </Module>
      <Module
        title={t("ops.alarms.title")}
        hint={t("ops.alarms.hint")}
        icon={BellRing}
        action={
          sonando > 0 ? (
            <Badge tone="critical">{t("ops.alarms.firing", { n: sonando })}</Badge>
          ) : data.alarms.length > 0 ? (
            <Badge tone="ok">{t("ops.alarm.ok")}</Badge>
          ) : undefined
        }
      >
        {data.alarms.length === 0 ? (
          <p className="text-sm text-fg-2">{t("ops.alarms.none")}</p>
        ) : (
          <>
            {sonando === 0 ? <p className="text-xs text-ok-fg">{t("ops.alarms.allOk")}</p> : null}
            <ul className="divide-y divide-border">
              {sortAlarms(data.alarms).map((a) => {
                const e = alarmState(a.state);
                return (
                  <li key={a.name} className="flex min-h-8 items-center gap-2 py-1">
                    <span className="min-w-0 flex-1 truncate text-sm text-fg">{t(alarmKey(a.name))}</span>
                    {a.since ? (
                      <span className="shrink-0 text-xs text-fg-3">
                        {t("ops.alarm.since", { time: dateTime(a.since) ?? "" })}
                      </span>
                    ) : null}
                    <Badge tone={e.tone}>{t(e.key)}</Badge>
                  </li>
                );
              })}
            </ul>
          </>
        )}
      </Module>
    </div>
  );
}
