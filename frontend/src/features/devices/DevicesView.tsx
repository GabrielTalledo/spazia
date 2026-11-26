// Consola de dispositivos `/ops/devices` y `/ops/devices/:nodeId` (SPEC-009): lista y ficha lateral; en pantallas angostas, una a la vez.
import { Cpu, TriangleAlert } from "lucide-react";
import { useParams } from "react-router";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { useMediaQuery } from "../../app/useMediaQuery";
import { useMe } from "../../app/useSession";
import { registerMessages, t } from "../../i18n";
import { devicesMessages } from "../../i18n/devices";
import { FleetSummary } from "./FleetSummary";
import { DevicesList } from "./DevicesList";
import { useDeviceNodes } from "./hooks";
import { NodeSheet } from "./NodeSheet";

registerMessages(devicesMessages);

export default function DevicesView() {
  const { nodeId } = useParams();
  const { role } = useMe();
  const admin = role === "admin";
  const ancha = useMediaQuery("(min-width: 1024px)");
  const { nodes, names, espacios, status, refetch } = useDeviceNodes();
  const fichaSola = Boolean(nodeId) && !ancha;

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
        spaces={espacios}
        selectedId={nodeId}
        admin={admin}
        compact={Boolean(nodeId)}
      />
    );

  return (
    <section className="flex flex-col gap-(--gap) lg:h-full lg:min-h-0">
      <h1 className="text-title text-fg">{t("devices.title")}</h1>
      {!fichaSola && status === "success" && nodes.length > 0 ? <FleetSummary nodes={nodes} /> : null}
      <div
        className={
          nodeId && ancha
            ? "grid min-h-0 flex-1 grid-cols-[minmax(0,1fr)_480px] grid-rows-[minmax(0,1fr)] gap-(--gap) xl:grid-cols-[minmax(0,1fr)_minmax(0,2fr)] 2xl:grid-cols-[420px_minmax(0,1fr)]"
            : "lg:min-h-0 lg:flex-1"
        }
      >
        {fichaSola ? null : <div className="lg:h-full lg:min-h-0 lg:overflow-y-auto">{lista}</div>}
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
