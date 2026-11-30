// Consola de dispositivos `/ops/devices` y `/ops/devices/:nodeId` (SPEC-009): lista y ficha lateral; en pantallas angostas, una a la vez.
import { Cpu, Plus, TriangleAlert } from "lucide-react";
import { useParams, useSearchParams } from "react-router";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { useMediaQuery } from "../../app/useMediaQuery";
import { useMe } from "../../app/useSession";
import { registerMessages, t } from "../../i18n";
import { devicesMessages } from "../../i18n/devices";
import { fleetMessages as fleetOpsMessages } from "../../i18n/es/fleet";
import { ViewSwitch } from "./ViewSwitch";
import { FleetSummary } from "./FleetSummary";
import { DevicesList } from "./DevicesList";
import { FleetHealthPanel } from "./FleetHealthPanel";
import { RecentLinks } from "./RecentLinks";
import { SpaceHealth } from "./SpaceHealth";
import { ModesBoard } from "./ModesBoard";
import { useDeviceNodes } from "./hooks";
import { NodeSheet } from "./NodeSheet";
import { OnboardingPanel } from "./OnboardingPanel";

registerMessages(devicesMessages);
registerMessages(fleetOpsMessages);

export default function DevicesView() {
  const { nodeId } = useParams();
  const { role } = useMe();
  const admin = role === "admin";
  const ancha = useMediaQuery("(min-width: 1024px)");
  const [params, setParams] = useSearchParams();
  const alta = admin && params.get("alta") === "1";
  const { nodes, names, espacios, todos, status, refetch } = useDeviceNodes();
  const fichaSola = Boolean(nodeId) && !ancha;
  const salud = !nodeId && !alta && params.get("vista") === "flota";

  let lista;
  if (status === "pending") lista = <Skeleton className="h-64" />;
  else if (status === "error")
    lista = (
      <EmptyState
        icon={TriangleAlert}
        title={t("devices.error.title")}
        hint={t("devices.error.hint")}
        action={<Button onClick={() => void refetch()}>{t("state.retry")}</Button>}
      />
    );
  else if (nodes.length === 0)
    lista = <EmptyState icon={Cpu} title={t("devices.empty.title")} hint={t("devices.empty.hint")} />;
  else
    lista = (
      <DevicesList
        nodes={nodes}
        names={names}
        spaces={todos}
        selectedId={nodeId}
        admin={admin}
        compact={Boolean(nodeId)}
      />
    );

  return (
    <section className="flex flex-col gap-(--gap) lg:h-full lg:min-h-0">
      <div className="flex flex-wrap items-center justify-between gap-2">
        <div className="flex flex-wrap items-center gap-3">
          <h1 className="text-title text-fg">{t("devices.title")}</h1>
          {nodeId || alta ? null : <ViewSwitch health={salud} />}
        </div>
        {admin && !alta ? (
          <Button
            onClick={() =>
              setParams((p) => new URLSearchParams({ ...Object.fromEntries(p), alta: "1" }), { replace: false })
            }
          >
            <Plus size={14} aria-hidden="true" />
            {t("devices.onb.start")}
          </Button>
        ) : null}
      </div>
      {alta ? (
        <OnboardingPanel
          spaces={espacios}
          onClose={() =>
            setParams((p) => {
              const n = new URLSearchParams(p);
              n.delete("alta");
              return n;
            })
          }
        />
      ) : null}
      {salud ? (
        <div className="grid content-start gap-(--gap) pb-(--gap) lg:min-h-0 lg:flex-1 lg:overflow-y-auto">
          <FleetHealthPanel />
          <ModesBoard admin={admin} />
        </div>
      ) : null}
      {salud || alta || fichaSola ? null : status === "pending" ? (
        // Reserva el alto de la franja de resumen: al llegar los nodos la lista no se desplaza (RNF-17).
        <div aria-hidden="true" className="grid grid-cols-2 gap-(--gap) sm:grid-cols-4">
          {Array.from({ length: 4 }, (_, i) => (
            <Skeleton key={i} className="h-9" />
          ))}
        </div>
      ) : status === "success" && nodes.length > 0 ? (
        <FleetSummary nodes={nodes} />
      ) : null}
      <div
        hidden={alta || salud}
        className={
          nodeId && ancha
            ? "grid min-h-0 flex-1 grid-cols-[minmax(0,1fr)_480px] grid-rows-[minmax(0,1fr)] gap-(--gap) xl:grid-cols-[minmax(0,1fr)_minmax(0,2fr)] 2xl:grid-cols-[420px_minmax(0,1fr)]"
            : "lg:min-h-0 lg:flex-1"
        }
      >
        {fichaSola ? null : (
          <div className="flex flex-col gap-(--gap) lg:h-full lg:min-h-0 lg:overflow-y-auto">
            {lista}
            {/* Sin ficha abierta, la lista se acompaña de la salud por espacio y las últimas conexiones, como en la flota. */}
            {!nodeId && status === "success" && nodes.length > 0 ? (
              <div className="@container">
                <div className="grid items-start gap-(--gap) @4xl:grid-cols-[minmax(0,3fr)_minmax(0,2fr)]">
                  <SpaceHealth nodes={nodes} spaces={todos} />
                  <RecentLinks nodes={nodes} names={names} />
                </div>
              </div>
            ) : null}
          </div>
        )}
        {nodeId ? (
          <div className="lg:h-full lg:min-h-0">
            <NodeSheet
              nodeId={nodeId}
              name={names.get(nodeId) ?? t("devices.sheet.label")}
              admin={admin}
              wide={ancha}
            />
          </div>
        ) : null}
      </div>
    </section>
  );
}
