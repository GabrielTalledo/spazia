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
    <section className="flex flex-col gap-(--gap)">
      <h1 className="text-title text-fg">{t("devices.title")}</h1>
      <div className={nodeId && ancha ? "grid grid-cols-[minmax(0,1fr)_480px] items-start gap-(--gap)" : undefined}>
        {fichaSola ? null : lista}
        {nodeId ? (
          <div className={ancha ? "sticky top-0" : undefined}>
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
