// Modo propio de un nodo (FE-59): elegir, aplicar y seguir hasta que el nodo lo informe; en cuarentena o de baja no se cambia.
import { useQueryClient } from "@tanstack/react-query";
import { useState } from "react";
import { Button } from "../../components/ui/Button";
import { registerMessages, t } from "../../i18n";
import { fleetMessages as fleetOpsMessages } from "../../i18n/es/fleet";
import { ApplyBanner } from "./ApplyBanner";
import { getNode } from "./api";
import { setNodeMode, type DeviceNode, type NodeMode } from "./fleetApi";
import { dkeys } from "./hooks";
import { ModeSelector } from "./ModeSelector";
import { useApplyTracker } from "./useApplyTracker";

registerMessages(fleetOpsMessages);

export function NodeModeControl({ node, name }: { node: DeviceNode; name: string }) {
  const cliente = useQueryClient();
  const actual: NodeMode = node.mode ?? "normal";
  const [elegido, setElegido] = useState<NodeMode | null>(null);
  const seguimiento = useApplyTracker();
  const valor = elegido ?? actual;
  const bloqueo = node.status === "retired" ? "Retired" : node.quarantine_state ? "Quarantine" : null;

  const aplicar = () =>
    void seguimiento
      .track(
        async () => (await setNodeMode(node.node_id, valor)).applied,
        async () => {
          const n = await getNode(node.node_id);
          return n.mode === valor && n.config_sync === "in_sync";
        },
      )
      .finally(() => {
        void cliente.invalidateQueries({ queryKey: dkeys.nodes });
        void cliente.invalidateQueries({ queryKey: dkeys.node(node.node_id) });
      });

  return (
    <div className="flex min-w-0 flex-col gap-1.5">
      <div className="flex flex-wrap items-center gap-2">
        <ModeSelector
          label={t("fleetOps.mode.pick", { name })}
          value={valor}
          disabled={Boolean(bloqueo) || seguimiento.busy}
          onChange={(m) => {
            setElegido(m);
            seguimiento.reset();
          }}
        />
        <Button
          variant="outline"
          aria-label={t("fleetOps.mode.applyName", { name })}
          disabled={Boolean(bloqueo) || seguimiento.busy || valor === actual}
          onClick={aplicar}
        >
          {seguimiento.busy ? t("fleetOps.mode.applying") : t("fleetOps.mode.apply")}
        </Button>
        {node.mode_source ? (
          <span className="text-xs text-fg-2">{t(`fleetOps.mode.source.${node.mode_source}`)}</span>
        ) : null}
      </div>
      {bloqueo ? <p className="text-xs text-fg-2">{t(`fleetOps.mode.blocked${bloqueo}`)}</p> : null}
      <ApplyBanner state={seguimiento.state} onDismiss={seguimiento.reset} />
    </div>
  );
}

export function NodeModeCard({ node, name }: { node: DeviceNode; name: string }) {
  return (
    <section
      aria-label={t("fleetOps.mode.nodeTitle")}
      className="flex flex-col gap-2 rounded-card border border-border bg-surface p-(--pad-card)"
    >
      <div className="flex flex-wrap items-baseline gap-x-2">
        <h3 className="text-base font-semibold text-fg">{t("fleetOps.mode.nodeTitle")}</h3>
        <p className="text-xs text-fg-2">{t("fleetOps.mode.nodeHint")}</p>
      </div>
      <NodeModeControl node={node} name={name} />
    </section>
  );
}
