// Vista «Nodos y flota» (/admin/nodes, FE-52 a FE-54, FE-57, FE-60; solo administrador): salud de la flota, alta guiada,
// lista de nodos, reasignación y baja, y actualizaciones por etapas. Base: la consola de dispositivos de Spazia (alta y lista) y la vista de nodos del MVP, recreadas (sin importar archivos).
import { ArrowRight, Cpu, Plus, TriangleAlert } from "lucide-react";
import { Link, useSearchParams } from "react-router";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { registerMessages, t, type Key } from "../../i18n";
import { devicesMessages } from "../../i18n/devices";
import { fleetMessages as fleetOpsMessages } from "../../i18n/es/fleet";
import { useTotpGuard } from "../identity/TotpDialog";
import { Module } from "../notifications/parts";
import { DevicesList } from "./DevicesList";
import { FleetJobs } from "./FleetJobs";
import { FleetManage } from "./FleetManage";
import { fleetHealth } from "./fleetModel";
import { fleetMessages } from "./fleetMessages";
import { useDeviceNodes } from "./hooks";
import { useFleetHealth } from "./useFleetHealth";
import { OnboardingPanel } from "./OnboardingPanel";

registerMessages(devicesMessages);
registerMessages(fleetMessages);
registerMessages(fleetOpsMessages);

function HealthStrip({ nodes }: { nodes: Parameters<typeof fleetHealth>[0] }) {
  // La salud calculada por el servidor manda, para no contradecir a «Flota»; el cálculo local cubre la espera o una falla.
  const servidor = useFleetHealth().data;
  const local = fleetHealth(nodes);
  const s = servidor
    ? { ...local, online: servidor.online, alarm: servidor.with_alarm, outdated: servidor.outdated_agent }
    : local;
  const celdas: [Key, number, boolean][] = [
    ["fleet.health.online", s.online, false],
    ["fleet.health.alarm", s.alarm, s.alarm > 0],
    ["fleet.health.outdated", s.outdated, s.outdated > 0],
    ["fleet.health.pending", s.pending, false],
  ];
  return (
    <ul aria-label={t("fleet.health.label")} className="grid grid-cols-2 gap-(--gap) sm:grid-cols-4">
      {celdas.map(([clave, valor, atencion]) => (
        <li
          key={clave}
          className="flex items-baseline justify-between gap-2 rounded-card border border-border bg-surface px-(--pad-card) py-1.5"
        >
          <span className="text-sm text-fg-2">{t(clave)}</span>
          <span
            className={atencion ? "num text-base font-semibold text-warn-fg" : "num text-base font-semibold text-fg"}
          >
            {valor}
          </span>
        </li>
      ))}
    </ul>
  );
}

export default function FleetView() {
  const [params, setParams] = useSearchParams();
  const alta = params.get("alta") === "1";
  const { nodes, names, espacios, todos, status, refetch } = useDeviceNodes();
  const { run, dialog } = useTotpGuard();
  const cambiarAlta = (abierta: boolean) =>
    setParams((p) => {
      const n = new URLSearchParams(p);
      if (abierta) n.set("alta", "1");
      else n.delete("alta");
      return n;
    });

  if (status === "pending")
    return (
      <section className="flex flex-col gap-(--gap) pb-(--gap)" role="status" aria-label={t("state.loading")}>
        <Skeleton className="h-12" />
        <div className="grid grid-cols-2 gap-(--gap) sm:grid-cols-4">
          {Array.from({ length: 4 }, (_, i) => (
            <Skeleton key={i} className="h-9" />
          ))}
        </div>
        <Skeleton className="h-64" />
      </section>
    );

  return (
    <section className="flex flex-col gap-(--gap) pb-(--gap)">
      <header className="flex flex-wrap items-end gap-x-2 gap-y-1">
        <div className="min-w-0 basis-full sm:basis-0 sm:flex-1">
          <h1 className="text-title font-semibold text-fg">{t("fleet.title")}</h1>
          <p className="text-sm text-fg-2">{t("fleet.hint")}</p>
        </div>
        <Link
          to="/admin/fleet"
          className="inline-flex min-h-(--control-h) items-center gap-1 text-sm font-medium text-accent underline-offset-2 hover:underline"
        >
          {t("fleetOps.healthLink")}
          <ArrowRight size={14} aria-hidden="true" />
        </Link>
        {alta ? null : (
          <Button onClick={() => cambiarAlta(true)}>
            <Plus size={14} aria-hidden="true" />
            {t("devices.onb.start")}
          </Button>
        )}
      </header>
      {alta ? <OnboardingPanel spaces={espacios} onClose={() => cambiarAlta(false)} /> : null}
      {status === "error" ? (
        <EmptyState
          icon={TriangleAlert}
          title={t("fleet.error.title")}
          hint={t("fleet.error.hint")}
          action={<Button onClick={() => void refetch()}>{t("state.retry")}</Button>}
        />
      ) : (
        <>
          <HealthStrip nodes={nodes} />
          <div className="grid items-start gap-(--gap) xl:grid-cols-[minmax(0,1.3fr)_minmax(0,1fr)]">
            <Module title={t("fleet.nodes.title")} hint={t("fleet.nodes.hint")} icon={Cpu}>
              {nodes.length === 0 ? (
                <EmptyState icon={Cpu} title={t("devices.empty.title")} hint={t("devices.empty.hint")} />
              ) : (
                <DevicesList nodes={nodes} names={names} spaces={todos} admin compact={false} />
              )}
            </Module>
            <div className="grid min-w-0 content-start gap-(--gap)">
              <FleetManage nodes={nodes} names={names} spaces={todos} run={run} />
              <FleetJobs nodes={nodes} names={names} run={run} />
            </div>
          </div>
        </>
      )}
      {dialog}
    </section>
  );
}
