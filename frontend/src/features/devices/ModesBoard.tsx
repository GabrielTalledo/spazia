// Modos por espacio y por nodo (FE-59, D-28). Importado de `nodos/components/NodosBoard.tsx` del MVP como contenedor
// (estado, seguimiento del cambio, error con reintento y editor), ampliado a varios espacios y nodos y a sus perfiles.
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { Cpu, MapPin, TriangleAlert } from "lucide-react";
import { useState } from "react";
import type { SpaceSummary } from "../../api/endpoints";
import { Button } from "../../components/ui/Button";
import { EmptyState } from "../../components/ui/EmptyState";
import { Skeleton } from "../../components/ui/Skeleton";
import { t } from "../../i18n";
import { Module, Toast } from "../notifications/parts";
import { setSpaceMode, type DeviceNode, type NodeMode, type SpaceModeResult } from "./fleetApi";
import { inFleet } from "./fleetModel";
import { dkeys, useDeviceNodes } from "./hooks";
import { ModeProfiles } from "./ModeProfiles";
import { ModeSelector } from "./ModeSelector";
import { NodeModeControl } from "./NodeMode";
import { EmulatedBadge } from "./DevicesList";

function resultado(r: SpaceModeResult): string {
  const n = r.nodes.length;
  const partes = [n === 1 ? t("fleetOps.mode.spaceDoneOne") : t("fleetOps.mode.spaceDone", { n })];
  const omitidos = (motivo: SpaceModeResult["skipped"][number]["reason"]) =>
    r.skipped.filter((s) => s.reason === motivo).length;
  const motivos = [
    ["node_override", "fleetOps.mode.skippedOverride"],
    ["quarantined", "fleetOps.mode.skippedQuarantine"],
    ["retired", "fleetOps.mode.skippedRetired"],
  ] as const;
  for (const [motivo, clave] of motivos) if (omitidos(motivo)) partes.push(t(clave, { n: omitidos(motivo) }));
  return partes.join(" ");
}

function SpaceRow({ space, nodes }: { space: SpaceSummary; nodes: DeviceNode[] }) {
  const cliente = useQueryClient();
  const modos = new Set(nodes.map((n) => n.mode ?? "normal"));
  const comun: NodeMode = modos.size === 1 ? [...modos][0] : "normal";
  const [elegido, setElegido] = useState<NodeMode | null>(null);
  const valor = elegido ?? comun;
  const aplicar = useMutation({
    mutationFn: () => setSpaceMode(space.space_id, valor),
    onSuccess: () => void cliente.invalidateQueries({ queryKey: dkeys.nodes }),
  });
  return (
    <li className="flex flex-wrap items-center gap-2 py-1.5">
      <span className="flex basis-full items-baseline gap-2">
        <span className="truncate text-sm font-medium text-fg">{space.name}</span>
        <span className="num shrink-0 text-xs text-fg-2">
          {nodes.length === 1 ? t("fleetOps.mode.spaceNode") : t("fleetOps.mode.spaceNodes", { n: nodes.length })}
        </span>
      </span>
      <ModeSelector
        label={t("fleetOps.mode.spacePick", { name: space.name })}
        value={valor}
        onChange={(m) => {
          setElegido(m);
          aplicar.reset();
        }}
        disabled={aplicar.isPending}
      />
      <Button
        variant="outline"
        aria-label={t("fleetOps.mode.spaceApplyName", { name: space.name })}
        disabled={aplicar.isPending || nodes.length === 0}
        onClick={() => aplicar.mutate()}
      >
        {aplicar.isPending ? t("fleetOps.mode.applying") : t("fleetOps.mode.spaceApply")}
      </Button>
      <div className="basis-full">
        <Toast
          collapse
          error={aplicar.isError}
          text={aplicar.isError ? t("fleetOps.mode.spaceError") : aplicar.data ? resultado(aplicar.data) : null}
        />
      </div>
    </li>
  );
}

export function ModesBoard({ admin }: { admin: boolean }) {
  const { nodes, names, espacios, status, refetch } = useDeviceNodes();
  const flota = inFleet(nodes);
  if (status === "pending") return <Skeleton className="h-64" />;
  if (status === "error")
    return (
      <EmptyState
        icon={TriangleAlert}
        title={t("fleetOps.mode.nodesError")}
        action={<Button onClick={() => void refetch()}>{t("state.retry")}</Button>}
      />
    );
  return (
    <div className="grid gap-(--gap)">
      <div className="grid items-start gap-(--gap) xl:grid-cols-2">
        <Module title={t("fleetOps.mode.spaceTitle")} hint={t("fleetOps.mode.spaceHint")} icon={MapPin}>
          {espacios.length === 0 ? (
            <p className="text-sm text-fg-2">{t("fleetOps.mode.noSpaces")}</p>
          ) : (
            <ul aria-label={t("fleetOps.mode.spaceTitle")} className="divide-y divide-border">
              {espacios.map((s) => (
                <SpaceRow key={s.space_id} space={s} nodes={flota.filter((n) => n.space_id === s.space_id)} />
              ))}
            </ul>
          )}
        </Module>
        <Module title={t("fleetOps.mode.nodesTitle")} hint={t("fleetOps.mode.nodesHint")} icon={Cpu}>
          {flota.length === 0 ? (
            <p className="text-sm text-fg-2">{t("fleetOps.mode.nodesEmpty")}</p>
          ) : (
            <ul aria-label={t("fleetOps.mode.nodesTitle")} className="divide-y divide-border">
              {flota.map((n) => (
                <li key={n.node_id} className="grid gap-1 py-1.5">
                  <span className="flex flex-wrap items-center gap-2 text-sm font-medium text-fg">
                    {names.get(n.node_id)}
                    {admin && n.is_emulated ? <EmulatedBadge /> : null}
                  </span>
                  <NodeModeControl node={n} name={names.get(n.node_id) ?? ""} />
                </li>
              ))}
            </ul>
          )}
        </Module>
      </div>
      <ModeProfiles editable={admin} />
    </div>
  );
}
