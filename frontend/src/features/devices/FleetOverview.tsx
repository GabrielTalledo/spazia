// Panorama bajo la salud (FE-60, solo administrador): la tabla de nodos y tres resúmenes con datos que la flota ya
// entrega (vencimientos de certificados, actualizaciones recientes y modos de trabajo). Ninguno repite los conteos de
// arriba. El MVP no tiene un panorama de flota (`NodosBoard` muestra un solo nodo): se reutilizan `DevicesList` y los
// módulos de las demás pestañas, y las filas compactas siguen a `Resumen` del historial del MVP.
import { useQuery } from "@tanstack/react-query";
import { ArrowRight, KeyRound, Rocket, SlidersHorizontal, TriangleAlert } from "lucide-react";
import { useId, type ReactNode } from "react";
import { Link } from "react-router";
import { Badge } from "../../components/ui/Badge";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Progress } from "../../components/ui/Progress";
import { Skeleton } from "../../components/ui/Skeleton";
import { StatusPill } from "../../components/ui/StatusPill";
import { registerMessages, t } from "../../i18n";
import { Module } from "../notifications/parts";
import { DevicesList } from "./DevicesList";
import { listDeployments, listFleetCertificates, listModeProfiles, type DeviceNode } from "./fleetApi";
import { fleetMessages } from "./fleetMessages";
import { certTone, DEPLOY_STATE, formatDate, inFleet, leftText, stageProgress } from "./fleetModel";
import { useDeviceNodes } from "./hooks";
import { MODE_ICON, MODES } from "./ModeSelector";
import { describeValue, toDraft } from "./profileModel";
import { useFleetHealth } from "./useFleetHealth";

registerMessages(fleetMessages);

const CERTS = 6;
const JOBS = 4;
const EN_MODO = 4;

function More({ to, children }: { to: string; children: ReactNode }) {
  return (
    <Link
      to={to}
      className="group inline-flex min-h-6 shrink-0 items-center gap-1 text-sm font-medium text-accent underline-offset-2 hover:underline"
    >
      {children}
      <ArrowRight
        size={14}
        aria-hidden="true"
        className="transition-transform duration-(--dur-fast) ease-spazia motion-safe:group-hover:translate-x-0.5"
      />
    </Link>
  );
}

/** Esqueleto, error con reintento o contenido de un resumen. */
function State({
  query,
  error,
  children,
}: {
  query: { status: "pending" | "error" | "success"; refetch: () => unknown };
  error: string;
  children: () => ReactNode;
}) {
  if (query.status === "pending") return <Skeleton className="h-32" />;
  if (query.status === "error")
    return (
      <div role="alert" className="flex flex-col items-start gap-2 text-sm text-critical-fg">
        <p>{error}</p>
        <Button variant="outline" onClick={() => void query.refetch()}>
          {t("state.retry")}
        </Button>
      </div>
    );
  return <>{children()}</>;
}

function Expiries({ names }: { names: Map<string, string> }) {
  const lista = useQuery({
    queryKey: ["devices", "certificates", "fleet", 365],
    queryFn: ({ signal }) => listFleetCertificates(365, { signal }),
    refetchInterval: 60_000,
  });
  return (
    <Module
      title={t("fleetOps.overview.expiries")}
      icon={KeyRound}
      action={<More to="/admin/fleet?vista=certificates">{t("fleetOps.overview.expiriesAll")}</More>}
    >
      <State query={lista} error={t("fleetOps.certs.errorTitle")}>
        {() => {
          const filas = [...(lista.data?.items ?? [])].sort((a, b) => a.days_left - b.days_left);
          const resto = filas.length - CERTS;
          if (filas.length === 0) return <p className="text-sm text-fg-2">{t("fleetOps.overview.expiriesNone")}</p>;
          return (
            <>
              <ul aria-label={t("fleetOps.overview.expiries")} className="divide-y divide-border">
                {filas.slice(0, CERTS).map((c) => (
                  <li key={c.certificate_id} className="flex items-center justify-between gap-2 py-1">
                    <span className="min-w-0">
                      <Link
                        to={`/ops/devices/${encodeURIComponent(c.node_id)}`}
                        className="block truncate text-sm font-medium text-fg underline-offset-2 hover:underline"
                      >
                        {names.get(c.node_id) ?? t("devices.sheet.label")}
                      </Link>
                      <span className="num block text-xs text-fg-2">
                        {t("fleetOps.certs.until", { date: formatDate(c.not_after) })}
                      </span>
                    </span>
                    <StatusPill tone={certTone(c.days_left)}>{leftText(c.days_left)}</StatusPill>
                  </li>
                ))}
              </ul>
              {resto > 0 ? (
                <p className="text-xs text-fg-2">
                  {resto === 1
                    ? t("fleetOps.overview.expiriesMoreOne")
                    : t("fleetOps.overview.expiriesMore", { n: resto })}
                </p>
              ) : null}
            </>
          );
        }}
      </State>
    </Module>
  );
}

function Updates() {
  const lista = useQuery({
    queryKey: ["devices", "deployments"],
    queryFn: ({ signal }) => listDeployments({ signal }),
    staleTime: 15_000,
    refetchInterval: 30_000,
  });
  return (
    <Module
      title={t("fleet.jobs.list")}
      icon={Rocket}
      action={<More to="/admin/nodes">{t("fleetOps.overview.updatesAll")}</More>}
    >
      <State query={lista} error={t("fleet.jobs.error")}>
        {() =>
          lista.data?.items.length ? (
            <ul aria-label={t("fleet.jobs.list")} className="divide-y divide-border">
              {lista.data.items.slice(0, JOBS).map((d) => {
                const estado = DEPLOY_STATE[d.state];
                const { done, total } = stageProgress(d);
                const texto =
                  total === 1
                    ? t("fleetOps.overview.stagesDoneOne", { done })
                    : t("fleetOps.overview.stagesDone", { done, total });
                return (
                  <li key={d.agent_deployment_id} className="grid gap-1 py-1.5">
                    <span className="flex items-center justify-between gap-2">
                      <span className="num truncate text-sm font-medium text-fg">
                        {t("fleetOps.overview.version", { version: d.version })}
                      </span>
                      <Badge tone={estado.tone}>{t(estado.key)}</Badge>
                    </span>
                    <Progress
                      value={done}
                      max={Math.max(1, total)}
                      tone={d.state === "aborted" || d.state === "failed" ? "critical" : "accent"}
                      aria-label={t("fleetOps.overview.progressName", { version: d.version })}
                      aria-valuetext={texto}
                    />
                    <span className="num text-xs text-fg-2">{texto}</span>
                  </li>
                );
              })}
            </ul>
          ) : (
            <EmptyState icon={Rocket} title={t("fleet.jobs.none")} hint={t("fleet.jobs.noneHint")} />
          )
        }
      </State>
    </Module>
  );
}

interface ModesProps {
  nodes: DeviceNode[];
  names: Map<string, string>;
  spaces: { space_id: string; name: string }[];
}

function Modes({ nodes, names, spaces }: ModesProps) {
  const perfiles = useQuery({
    queryKey: ["devices", "mode-profiles"],
    queryFn: ({ signal }) => listModeProfiles({ signal }),
  });
  return (
    <Module
      title={t("fleetOps.overview.modes")}
      icon={SlidersHorizontal}
      action={<More to="/admin/fleet?vista=modes">{t("fleetOps.overview.modesAll")}</More>}
    >
      <State query={perfiles} error={t("fleetOps.profiles.error")}>
        {() => (
          <ul aria-label={t("fleetOps.overview.modes")} className="divide-y divide-border">
            {MODES.map((m) => {
              const perfil = perfiles.data?.find((p) => p.mode === m);
              const enModo = nodes.filter((n) => (n.mode ?? "normal") === m);
              const borrador = perfil ? toDraft(perfil) : null;
              const Icono = MODE_ICON[m];
              const resto = enModo.length - EN_MODO;
              return (
                <li key={m} className="flex items-start gap-2 py-1.5">
                  <Icono size={14} aria-hidden="true" className="mt-0.5 shrink-0 text-fg-2" />
                  <div className="min-w-0 flex-1">
                    <span className="flex items-baseline justify-between gap-2">
                      <span className="text-sm font-medium text-fg">{t(`fleetOps.mode.${m}`)}</span>
                      <span key={enModo.length} className="num datum-flash shrink-0 text-sm text-fg">
                        {enModo.length === 0
                          ? t("fleetOps.overview.noNodes")
                          : enModo.length === 1
                            ? t("fleetOps.mode.spaceNode")
                            : t("fleetOps.mode.spaceNodes", { n: enModo.length })}
                      </span>
                    </span>
                    {borrador ? (
                      <span className="num block text-xs text-fg-2">
                        {t("fleetOps.overview.intervals", {
                          reading: describeValue("reading_interval_s", borrador),
                          photo:
                            borrador.capture_interval_s === null
                              ? t("fleetOps.overview.noPhotos")
                              : t("fleetOps.overview.photo", {
                                  value: describeValue("capture_interval_s", borrador),
                                }),
                        })}
                      </span>
                    ) : null}
                    {enModo.length > 0 ? (
                      <ul aria-label={t("fleetOps.overview.modeNodes", { mode: t(`fleetOps.mode.${m}`) })}>
                        {enModo.slice(0, EN_MODO).map((n) => (
                          <li key={n.node_id}>
                            <Link
                              to={`/ops/devices/${encodeURIComponent(n.node_id)}`}
                              className="flex min-h-6 items-center justify-between gap-2 text-xs underline-offset-2 hover:underline"
                            >
                              <span className="truncate text-fg">
                                {names.get(n.node_id) ?? t("devices.sheet.label")}
                              </span>{" "}
                              <span className="truncate text-fg-2">
                                {n.space_id
                                  ? spaces.find((s) => s.space_id === n.space_id)?.name
                                  : t("devices.noSpace")}
                              </span>
                            </Link>
                          </li>
                        ))}
                      </ul>
                    ) : null}
                    {resto > 0 ? (
                      <span className="num block text-xs text-fg-2">
                        {resto === 1
                          ? t("fleetOps.overview.modeMoreOne")
                          : t("fleetOps.overview.modeMore", { n: resto })}
                      </span>
                    ) : null}
                  </div>
                </li>
              );
            })}
          </ul>
        )}
      </State>
    </Module>
  );
}

export function FleetOverview() {
  const salud = useFleetHealth();
  const { nodes, names, espacios, status, refetch } = useDeviceNodes();
  const titulo = useId();
  // Se monta cuando la salud ya ocupó su sitio, para no desplazar nada; sin nodos basta el vacío de arriba.
  if (salud.status !== "success" || salud.data.total === 0) return null;
  if (status === "pending") return <Skeleton className="h-48" />;
  if (status === "error")
    return (
      <EmptyState
        icon={TriangleAlert}
        title={t("devices.error.title")}
        hint={t("devices.error.hint")}
        action={<Button onClick={() => void refetch()}>{t("state.retry")}</Button>}
      />
    );
  const flota = inFleet(nodes);
  return (
    <div className="@container flex min-w-0 flex-col gap-(--gap)">
      <section aria-labelledby={titulo} className="flex min-w-0 flex-col gap-(--gap)">
        <h2 id={titulo} className="text-base font-semibold text-fg">
          {t("fleetOps.overview.nodes")}
        </h2>
        <DevicesList nodes={flota} names={names} spaces={espacios} admin compact={false} />
      </section>
      <div className="grid gap-(--gap) @3xl:grid-cols-3">
        <Expiries names={names} />
        <Updates />
        <Modes nodes={flota} names={names} spaces={espacios} />
      </div>
    </div>
  );
}
