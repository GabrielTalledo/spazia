// Vista `/ops/alerts` para operador y administrador: resumen, lista filtrable por estado y severidad y detalle con el ciclo de
// la alerta y sus acciones (reconocer, silenciar con duración y cerrar), cada una con confirmación, y la pestaña «Reglas» con el
// editor de reglas (FE-43, FE-100). Se mantiene al día con el evento `alert` del flujo, sin sondeo. Base: vista de alertas del MVP (lista, detalle y contadores), adaptada a los tokens,
// al catálogo y al contrato de Spazia.
import { useMutation } from "@tanstack/react-query";
import { BellOff, ChevronLeft, CircleCheck, MonitorSmartphone, SearchX, TriangleAlert, X } from "lucide-react";
import { lazy, Suspense, useCallback, useEffect, useId, useState, type ReactNode } from "react";
import { useSearchParams } from "react-router";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { ApiError } from "../../api/http";
import { useMediaQuery } from "../../app/useMediaQuery";
import { SPACE_PARAM, useSpaces } from "../../app/useSpaces";
import { registerMessages, t } from "../../i18n";
import { cn } from "../../lib/cn";
import { useNow } from "../../routes/panel/hooks/useNow";
import { formatAge } from "../../routes/panel/lib/format";
import { NativeSelect } from "../spaces/NativeSelect";
import { ConfirmInline, describedBy, Field, Notice } from "../bookings/parts";
import type { Alert, AlertRule, AlertSeverity } from "./api";
import {
  ruleFor,
  useAlertAction,
  useAlertDetail,
  useAlertList,
  useAlertRules,
  useAlertStream,
  useVariableInfo,
  type AlertAction,
} from "./hooks";
import { alertsMessages } from "./messages";
import {
  actionsFor,
  ageSeconds,
  causeOf,
  durationMessage,
  formatValue,
  isSilenced,
  LOCAL_ALARM,
  localAlarmOf,
  problemMessage,
  SEVERITIES,
  SEVERITY,
  SILENCE_MINUTES,
  SILENCE_REASON_MAX,
  sortAlerts,
  STATE_FILTER_KEY,
  STATE_FILTERS,
  summarize,
  type Message,
  type StateFilterId,
  type VariableInfo,
  withFocused,
} from "./model";
import {
  AlertLine,
  AlertTabs,
  formatTime,
  ResponseProcedure,
  SEVERITY_EDGE,
  SeverityBadge,
  StateBadge,
  text,
  type AlertTab,
} from "./parts";
import { RulesPanel } from "./RulesPanel";
import { createDisplayMessage } from "../devices/api";

const AlertTask = lazy(() => import("./AlertTask"));

registerMessages(alertsMessages);

const SEV_PARAM = "sev";
const STATE_PARAM = "state";
const ALERT_PARAM = "alert";
const TAB_PARAM = "tab";
type SevFilter = AlertSeverity | "all";

const esFiltroEstado = (v: string | null): v is StateFilterId => STATE_FILTERS.some((f) => f === v);
const esFiltroSeveridad = (v: string | null): v is AlertSeverity => SEVERITIES.some((s) => s === v);

type Variable = (codigo: string | null | undefined) => VariableInfo | undefined;

export default function AlertsView() {
  const { espacios, status, refetch } = useSpaces();
  const [params, setParams] = useSearchParams();
  const slug = params.get(SPACE_PARAM);
  // El enlace de una notificación puede nombrar el espacio por su slug o por su identificador (CAMBIO-011).
  const espacio = espacios.find((e) => e.slug === slug || e.space_id === slug) ?? espacios[0] ?? null;

  if (status === "pending") return <Cargando />;
  if (status === "error") {
    return (
      <Marco>
        <EmptyState
          icon={TriangleAlert}
          title={t("alerts.error.title")}
          hint={t("alerts.error.hint")}
          action={<Button onClick={() => void refetch()}>{t("state.retry")}</Button>}
        />
      </Marco>
    );
  }
  if (!espacio) {
    return (
      <Marco>
        <EmptyState icon={BellOff} title={t("alerts.noSpace.title")} hint={t("alerts.noSpace.hint")} />
      </Marco>
    );
  }
  return (
    <Contenido
      key={espacio.space_id}
      spaceId={espacio.space_id}
      spaceName={espacio.name}
      params={params}
      setParams={setParams}
    />
  );
}

function Marco({ subtitle, children }: { subtitle?: string; children: ReactNode }) {
  return (
    <section className="flex h-full min-h-0 flex-col gap-(--gap)">
      <header className="flex flex-col gap-0.5">
        <h1 className="text-title text-fg">{t("alerts.title")}</h1>
        {subtitle ? <p className="text-sm text-fg-2">{subtitle}</p> : null}
      </header>
      {children}
    </section>
  );
}

function Cargando() {
  return (
    <Marco>
      <div aria-hidden="true" className="flex flex-col gap-(--gap)">
        <Skeleton className="h-10" />
        <Skeleton className="h-10" />
        <Skeleton className="h-48" />
      </div>
    </Marco>
  );
}

function Contenido({
  spaceId,
  spaceName,
  params,
  setParams,
}: {
  spaceId: string;
  spaceName: string;
  params: URLSearchParams;
  setParams: ReturnType<typeof useSearchParams>[1];
}) {
  const crudoEstado = params.get(STATE_PARAM);
  const crudoSev = params.get(SEV_PARAM);
  const estado: StateFilterId = esFiltroEstado(crudoEstado) ? crudoEstado : "active";
  const severidad: SevFilter = esFiltroSeveridad(crudoSev) ? crudoSev : "all";
  const alertId = params.get(ALERT_PARAM);
  const tab: AlertTab = params.get(TAB_PARAM) === "rules" ? "rules" : "alerts";
  const enAlertas = tab === "alerts";

  const ancha = useMediaQuery("(min-width: 1024px)");
  const ahora = useNow();
  const activas = useAlertList(spaceId, "active", enAlertas);
  const lista = useAlertList(spaceId, estado, enAlertas);
  const reglas = useAlertRules(spaceId);
  const variable = useVariableInfo(spaceId);
  useAlertStream();
  const enfocada = useAlertDetail(spaceId, alertId);
  const destacada = useDestacada(alertId);

  const cambiar = (cambios: Record<string, string | null>) => {
    const siguiente = new URLSearchParams(params);
    for (const [k, v] of Object.entries(cambios)) {
      if (v === null) siguiente.delete(k);
      else siguiente.set(k, v);
    }
    setParams(siguiente, { replace: k_replace(cambios) });
  };

  const visibles = withFocused(
    sortAlerts((lista.data ?? []).filter((a) => severidad === "all" || a.severity === severidad)),
    alertId ? enfocada.data : undefined,
  );
  const filtrado = estado !== "active" || severidad !== "all";
  const fichaSola = Boolean(alertId) && !ancha;

  const listaUi =
    lista.status === "pending" ? (
      <div
        aria-hidden="true"
        className="flex flex-col gap-1.5 rounded-card border border-border bg-surface p-(--pad-card)"
      >
        <Skeleton className="h-7" />
        <Skeleton className="h-7" />
        <Skeleton className="h-7" />
      </div>
    ) : lista.status === "error" ? (
      <EmptyState
        icon={TriangleAlert}
        title={t("alerts.error.title")}
        hint={t("alerts.error.hint")}
        action={<Button onClick={() => void lista.refetch()}>{t("state.retry")}</Button>}
      />
    ) : visibles.length === 0 ? (
      filtrado ? (
        <EmptyState
          icon={SearchX}
          title={t("alerts.emptyFiltered.title")}
          hint={t("alerts.emptyFiltered.hint")}
          action={
            <Button variant="outline" onClick={() => cambiar({ [STATE_PARAM]: null, [SEV_PARAM]: null })}>
              {t("alerts.filter.clear")}
            </Button>
          }
        />
      ) : (
        <EmptyState icon={CircleCheck} title={t("alerts.empty.title")} hint={t("alerts.empty.hint")} />
      )
    ) : (
      <div className="flex min-h-0 flex-col gap-1 rounded-card border border-border bg-surface p-(--pad-card)">
        <p className="num text-xs text-fg-2" aria-live="polite">
          {visibles.length === 1 ? t("alerts.list.count.one") : t("alerts.list.count.other", { n: visibles.length })}
        </p>
        <ul aria-label={t("alerts.list.label")} className="flex flex-col">
          {visibles.map((a) => {
            const causa = text(causeOf(a, ruleFor(reglas.data, a), variable));
            const elegida = a.alert_id === alertId;
            const llegada = a.alert_id === destacada.id;
            return (
              <li key={a.alert_id} ref={llegada ? destacada.ref : undefined} className="relative isolate">
                {llegada ? (
                  <span
                    aria-hidden="true"
                    className="link-focus pointer-events-none absolute inset-0 -z-10 rounded-control bg-accent-soft ring-2 ring-(--ring)"
                  />
                ) : null}
                <button
                  type="button"
                  aria-current={elegida ? "true" : undefined}
                  aria-label={t("alerts.list.open", { cause: causa })}
                  onClick={() => cambiar({ [ALERT_PARAM]: a.alert_id })}
                  className={cn(
                    "block w-full rounded-control text-left transition-colors duration-(--dur-fast) ease-spazia hover:bg-hover focus-visible:ring-2 focus-visible:ring-(--ring) focus-visible:outline-none motion-reduce:transition-none",
                    elegida && "bg-accent-soft hover:bg-accent-soft",
                  )}
                >
                  <AlertLine alert={a} cause={causa} now={ahora} selected={elegida} />
                </button>
              </li>
            );
          })}
        </ul>
      </div>
    );

  const pestanas = (
    <AlertTabs
      tab={tab}
      panelId="al-panel"
      onTab={(v) => cambiar({ [TAB_PARAM]: v === "rules" ? "rules" : null, [ALERT_PARAM]: null })}
    />
  );
  if (!enAlertas) {
    return (
      <Marco subtitle={t("alerts.rules.subtitle", { space: spaceName })}>
        {pestanas}
        <div role="tabpanel" id="al-panel" aria-labelledby="al-tab-rules" className="flex min-h-0 flex-1 flex-col">
          <RulesPanel spaceId={spaceId} wide={ancha} />
        </div>
      </Marco>
    );
  }

  return (
    <Marco subtitle={t("alerts.subtitle", { space: spaceName })}>
      {fichaSola ? null : pestanas}
      <div
        role="tabpanel"
        id="al-panel"
        aria-labelledby="al-tab-alerts"
        className="flex min-h-0 flex-1 flex-col gap-(--gap)"
      >
        {fichaSola ? null : (
          <>
            {activas.status === "success" ? <Resumen alertas={activas.data} /> : <Skeleton className="h-10" />}
            <Filtros
              estado={estado}
              severidad={severidad}
              onEstado={(v) => cambiar({ [STATE_PARAM]: v === "active" ? null : v })}
              onSeveridad={(v) => cambiar({ [SEV_PARAM]: v === "all" ? null : v })}
            />
          </>
        )}
        <div
          className={
            alertId && ancha
              ? "grid min-h-0 flex-1 grid-cols-[minmax(0,1fr)_minmax(0,1fr)] grid-rows-[minmax(0,1fr)] gap-(--gap) 2xl:grid-cols-[minmax(0,3fr)_minmax(0,2fr)]"
              : "min-h-0 flex-1"
          }
        >
          {fichaSola ? null : <div className="relative h-full min-h-0 overflow-y-auto">{listaUi}</div>}
          {alertId ? (
            <div className="relative h-full min-h-0 overflow-y-auto">
              <Detalle
                key={alertId}
                spaceId={spaceId}
                alertId={alertId}
                desde={lista.data?.find((a) => a.alert_id === alertId)}
                reglas={reglas.data}
                variable={variable}
                ahora={ahora}
                ancha={ancha}
                onClose={() => cambiar({ [ALERT_PARAM]: null })}
              />
            </div>
          ) : null}
        </div>
      </div>
    </Marco>
  );
}

/** Alerta que llegó por enlace: se desplaza a la vista y se destaca unos segundos (CAMBIO-011). */
function useDestacada(alertId: string | null) {
  const [id, setId] = useState(alertId);
  useEffect(() => {
    if (!id) return;
    const reloj = window.setTimeout(() => setId(null), 3000);
    return () => window.clearTimeout(reloj);
  }, [id]);
  const ref = useCallback((el: HTMLLIElement | null) => {
    const reducido = window.matchMedia?.("(prefers-reduced-motion: reduce)").matches;
    el?.scrollIntoView?.({ block: "nearest", behavior: reducido ? "auto" : "smooth" });
  }, []);
  return { id, ref };
}

/** Cambiar de filtro o de alerta reemplaza la entrada del historial solo para los filtros; abrir una alerta deja volver atrás. */
const k_replace = (cambios: Record<string, string | null>) => !(ALERT_PARAM in cambios) || TAB_PARAM in cambios;

function Resumen({ alertas }: { alertas: Alert[] }) {
  const r = summarize(alertas);
  const celdas = [
    { clave: "alerts.summary.active", n: r.active, fuerte: false },
    { clave: "alerts.summary.open", n: r.open, fuerte: r.open > 0 },
    { clave: "alerts.summary.high", n: r.high, fuerte: r.high > 0 },
  ] as const;
  return (
    <ul aria-label={t("alerts.summary.label")} className="grid grid-cols-3 gap-(--gap)">
      {celdas.map(({ clave, n, fuerte }) => (
        <li
          key={clave}
          className="flex min-w-0 flex-wrap items-baseline justify-between gap-x-2 rounded-card border border-border bg-surface px-(--pad-card) py-1.5"
        >
          <span className="min-w-0 text-sm text-fg-2">{t(clave)}</span>
          <span className={cn("num text-base font-semibold", fuerte ? "text-critical-fg" : "text-fg")}>{n}</span>
        </li>
      ))}
    </ul>
  );
}

function Filtros({
  estado,
  severidad,
  onEstado,
  onSeveridad,
}: {
  estado: StateFilterId;
  severidad: SevFilter;
  onEstado: (v: StateFilterId) => void;
  onSeveridad: (v: SevFilter) => void;
}) {
  const id = useId();
  return (
    <div role="group" aria-label={t("alerts.filter.label")} className="flex flex-wrap items-end gap-(--gap)">
      <div className="flex min-w-0 flex-col gap-1">
        <label htmlFor={`${id}-e`} className="text-sm font-medium text-fg">
          {t("alerts.filter.state")}
        </label>
        <NativeSelect
          id={`${id}-e`}
          value={estado}
          onChange={(e) => {
            const v = e.target.value;
            if (esFiltroEstado(v)) onEstado(v);
          }}
          className="w-44"
        >
          {STATE_FILTERS.map((f) => (
            <option key={f} value={f}>
              {t(STATE_FILTER_KEY[f])}
            </option>
          ))}
        </NativeSelect>
      </div>
      <fieldset className="flex min-w-0 flex-col gap-1">
        <legend className="mb-1 text-sm font-medium text-fg">{t("alerts.filter.severity")}</legend>
        <div className="flex flex-wrap gap-1">
          {(["all", ...SEVERITIES] as const).map((s) => (
            <Button
              key={s}
              variant={severidad === s ? "default" : "outline"}
              aria-pressed={severidad === s}
              onClick={() => onSeveridad(s)}
            >
              {s === "all" ? t("alerts.filter.all") : t(SEVERITY[s].key)}
            </Button>
          ))}
        </div>
      </fieldset>
    </div>
  );
}

type Confirmar = null | "ack" | "silence" | "close";

function Detalle({
  spaceId,
  alertId,
  desde,
  reglas,
  variable,
  ahora,
  ancha,
  onClose,
}: {
  spaceId: string;
  alertId: string;
  desde: Alert | undefined;
  reglas: AlertRule[] | undefined;
  variable: Variable;
  ahora: number;
  ancha: boolean;
  onClose: () => void;
}) {
  const detalle = useAlertDetail(spaceId, alertId);
  const accion = useAlertAction(spaceId);
  const [confirmar, setConfirmar] = useState<Confirmar>(null);
  const [minutos, setMinutos] = useState<number>(SILENCE_MINUTES[2]);
  const [motivo, setMotivo] = useState("");
  const [aviso, setAviso] = useState<{ kind: "ok" | "error"; message: Message } | null>(null);
  const id = useId();
  // Reenvío manual a la pantalla de los nodos del espacio (CAMBIO-017): estilo «Alerta», 10 minutos.
  const pantalla = useMutation({
    mutationFn: (v: { texto: string; severidad: AlertSeverity }) =>
      createDisplayMessage(spaceId, {
        text: v.texto,
        severity: SCREEN_SEVERITY[v.severidad],
        style: "alert",
        ends_at: new Date(Date.now() + 10 * 60_000).toISOString(),
      }),
    onSuccess: () => setAviso({ kind: "ok", message: { key: "alerts.action.screenDone" } }),
    onError: () => setAviso({ kind: "error", message: { key: "alerts.action.screenError" } }),
  });

  const alerta = detalle.data ?? desde;
  const cerrar = (
    <Button variant="ghost" onClick={onClose} aria-label={ancha ? t("alerts.detail.close") : undefined}>
      {ancha ? <X size={16} aria-hidden="true" /> : <ChevronLeft size={16} aria-hidden="true" />}
      {ancha ? null : t("alerts.title")}
    </Button>
  );

  if (!alerta) {
    if (detalle.status === "pending") {
      return (
        <div
          aria-hidden="true"
          className="flex flex-col gap-2 rounded-card border border-border bg-surface p-(--pad-card)"
        >
          <Skeleton className="h-6" />
          <Skeleton className="h-24" />
        </div>
      );
    }
    const ausente = detalle.error instanceof ApiError && (detalle.error.status === 404 || detalle.error.status === 403);
    return (
      <EmptyState
        icon={ausente ? SearchX : TriangleAlert}
        title={ausente ? t("alerts.detail.missing.title") : t("alerts.error.title")}
        hint={ausente ? t("alerts.detail.missing.hint") : t("alerts.error.hint")}
        action={cerrar}
      />
    );
  }

  const regla = ruleFor(reglas, alerta);
  const causa = text(causeOf(alerta, regla, variable));
  const info = variable(regla?.variable ?? alerta.variable);
  const valor = formatValue(alerta.trigger_value, info);
  const puede = actionsFor(alerta);
  const silenciada = isSilenced(alerta, ahora);

  const ejecutar = (a: AlertAction, hecho: Message) => {
    setAviso(null);
    accion.mutate(
      { alertId: alerta.alert_id, action: a },
      {
        onSuccess: () => {
          setConfirmar(null);
          setMotivo("");
          setAviso({ kind: "ok", message: hecho });
        },
        onError: (e) => {
          setConfirmar(null);
          const estado = e instanceof ApiError ? e.status : 0;
          const codigo = problemCode(e);
          setAviso({ kind: "error", message: { key: problemMessage(estado, codigo) } });
        },
      },
    );
  };

  const confirmacion =
    confirmar === "ack" ? (
      <ConfirmInline
        id={`${id}-c`}
        title={t("alerts.confirm.ack.title")}
        body={t("alerts.confirm.ack.body")}
        confirm={t("alerts.action.ack")}
        keep={t("alerts.action.keep")}
        busy={accion.isPending}
        onConfirm={() => ejecutar({ kind: "ack" }, { key: "alerts.done.ack" })}
        onKeep={() => setConfirmar(null)}
      />
    ) : confirmar === "silence" ? (
      <ConfirmInline
        id={`${id}-c`}
        title={t("alerts.confirm.silence.title", { duration: text(durationMessage(minutos)) })}
        body={t("alerts.confirm.silence.body")}
        confirm={t("alerts.action.silence")}
        keep={t("alerts.action.keep")}
        busy={accion.isPending}
        onConfirm={() =>
          ejecutar(
            { kind: "silence", body: { minutes: minutos, ...(motivo.trim() ? { reason: motivo.trim() } : {}) } },
            { key: "alerts.done.silence" },
          )
        }
        onKeep={() => setConfirmar(null)}
      />
    ) : confirmar === "close" ? (
      <ConfirmInline
        id={`${id}-c`}
        title={t("alerts.confirm.close.title")}
        body={t("alerts.confirm.close.body")}
        confirm={t("alerts.action.close")}
        keep={t("alerts.action.keep")}
        busy={accion.isPending}
        onConfirm={() => ejecutar({ kind: "close" }, { key: "alerts.done.close" })}
        onKeep={() => setConfirmar(null)}
      />
    ) : null;

  const ciclo: { clave: Parameters<typeof t>[0]; valor: string | null | undefined }[] = [
    { clave: "alerts.detail.opened", valor: alerta.opened_at },
    { clave: "alerts.detail.acknowledged", valor: alerta.acknowledged_at },
    { clave: "alerts.detail.silenced", valor: silenciada ? alerta.silenced_until : null },
    { clave: "alerts.detail.escalated", valor: alerta.escalated_at },
    { clave: "alerts.detail.closed", valor: alerta.closed_at },
  ];

  return (
    <article
      aria-labelledby={`${id}-t`}
      className={cn(
        "datum-flash flex flex-col gap-3 rounded-card border border-l-4 border-border bg-surface p-(--pad-card)",
        SEVERITY_EDGE[alerta.severity],
      )}
    >
      <header className="flex items-start justify-between gap-2">
        <div className="flex min-w-0 flex-col gap-1">
          <p className="text-xs text-fg-2">{t("alerts.detail.label")}</p>
          <h2 id={`${id}-t`} className="text-base font-semibold text-fg">
            {causa}
          </h2>
          <div className="flex flex-wrap items-center gap-1.5 text-xs text-fg-2">
            <SeverityBadge severity={alerta.severity} />
            <StateBadge state={alerta.state} />
            {silenciada && alerta.silenced_until ? (
              <span className="inline-flex items-center gap-1">
                <BellOff size={12} aria-hidden="true" />
                {t("alerts.silenced", { time: formatTime(alerta.silenced_until) })}
              </span>
            ) : null}
            <span className="num">{t("alerts.openedAgo", { age: formatAge(ageSeconds(alerta, ahora)) })}</span>
          </div>
        </div>
        {cerrar}
      </header>

      <dl className="grid grid-cols-[auto_minmax(0,1fr)] gap-x-3 gap-y-1 text-sm">
        <dt className="text-fg-2">{t("alerts.detail.value")}</dt>
        <dd className="num text-fg">{valor ?? t("alerts.detail.noValue")}</dd>
        {regla ? (
          <>
            <dt className="text-fg-2">{t("alerts.detail.rule")}</dt>
            <dd className="text-fg">
              {regla.hold_seconds > 0
                ? t("alerts.detail.hold", { n: Math.max(1, Math.round(regla.hold_seconds / 60)) })
                : t("alerts.detail.holdNone")}
            </dd>
            <dt className="text-fg-2">{t("alerts.detail.localAlarm")}</dt>
            <dd className="text-fg">{t(LOCAL_ALARM[localAlarmOf(regla)])}</dd>
          </>
        ) : null}
      </dl>

      <ResponseProcedure alert={alerta} />

      <section aria-labelledby={`${id}-ciclo`} className="flex flex-col gap-1">
        <h3 id={`${id}-ciclo`} className="text-sm font-semibold text-fg">
          {t("alerts.detail.lifecycle")}
        </h3>
        <ol className="flex flex-col gap-1 border-l border-border pl-3">
          {ciclo.map(({ clave, valor: v }) => (
            <li key={clave} className="flex flex-wrap items-baseline justify-between gap-x-2 text-sm">
              <span className={v ? "text-fg" : "text-fg-3"}>{t(clave)}</span>
              <span className={cn("num", v ? "text-fg" : "text-fg-3")}>
                {v ? formatTime(v) : t("alerts.detail.pending")}
              </span>
            </li>
          ))}
        </ol>
      </section>

      {aviso ? <Notice kind={aviso.kind} message={aviso.message} /> : null}

      {puede.close ? (
        <section className="flex flex-col gap-2 border-t border-border pt-3">
          {confirmacion ?? (
            <>
              <div className="flex flex-wrap gap-2">
                {puede.ack ? <Button onClick={() => setConfirmar("ack")}>{t("alerts.action.ack")}</Button> : null}
                <Button variant="outline" onClick={() => setConfirmar("close")}>
                  {t("alerts.action.close")}
                </Button>
                <Button
                  variant="ghost"
                  disabled={pantalla.isPending}
                  onClick={() => {
                    setAviso(null);
                    pantalla.mutate({ texto: causa.slice(0, SCREEN_TEXT_MAX), severidad: alerta.severity });
                  }}
                >
                  <MonitorSmartphone size={16} aria-hidden="true" />
                  {t("alerts.action.screen")}
                </Button>
              </div>
              {puede.silence ? (
                <div className="flex flex-col gap-2 rounded-control bg-sunken p-2">
                  <div className="flex flex-wrap items-end gap-2">
                    <Field id={`${id}-d`} label={t("alerts.action.silenceFor")}>
                      <NativeSelect
                        id={`${id}-d`}
                        value={minutos}
                        onChange={(e) => setMinutos(Number(e.target.value))}
                        className="w-32"
                      >
                        {SILENCE_MINUTES.map((m) => (
                          <option key={m} value={m}>
                            {text(durationMessage(m))}
                          </option>
                        ))}
                      </NativeSelect>
                    </Field>
                    <Button variant="outline" onClick={() => setConfirmar("silence")}>
                      <BellOff size={16} aria-hidden="true" />
                      {t("alerts.action.silence")}
                    </Button>
                  </div>
                  <Field
                    id={`${id}-m`}
                    label={t("alerts.action.silenceReason")}
                    hint={t("alerts.action.silenceReasonHint")}
                  >
                    <textarea
                      id={`${id}-m`}
                      value={motivo}
                      maxLength={SILENCE_REASON_MAX}
                      rows={2}
                      onChange={(e) => setMotivo(e.target.value)}
                      aria-describedby={describedBy(`${id}-m`, true, false)}
                      className="min-w-0 resize-y rounded-control border border-border-strong bg-surface px-2 py-1 text-base text-fg outline-none focus-visible:border-accent focus-visible:ring-2 focus-visible:ring-(--ring)"
                    />
                  </Field>
                </div>
              ) : puede.silenceBlockedByHigh ? (
                <p className="flex items-center gap-1.5 text-sm text-fg-2">
                  <BellOff size={14} aria-hidden="true" className="shrink-0" />
                  {t("alerts.action.silenceHighNever")}
                </p>
              ) : null}
            </>
          )}
        </section>
      ) : null}

      <Suspense fallback={null}>
        <AlertTask
          key={alerta.alert_id}
          spaceId={spaceId}
          alertId={alerta.alert_id}
          defaultPriority={alerta.severity}
        />
      </Suspense>
    </article>
  );
}

const SCREEN_TEXT_MAX = 140;
const SCREEN_SEVERITY: Record<AlertSeverity, "info" | "warning" | "critical"> = {
  low: "info",
  medium: "warning",
  high: "critical",
};

function problemCode(e: unknown): string | undefined {
  if (!e || typeof e !== "object" || !("problem" in e)) return undefined;
  const p = (e as { problem?: { code?: unknown } }).problem;
  return typeof p?.code === "string" ? p.code : undefined;
}
