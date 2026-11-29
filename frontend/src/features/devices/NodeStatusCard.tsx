// Cabecera de la ficha (importada de NodeStatusCard del MVP y mejorada): nombre legible, estado, versión, última conexión, cola y edición del nombre.
// Sin identificadores visibles (Constitución 10); «Nodo emulado» y el enlace al emulador solo para el administrador (R13).
import { useMutation, useQueryClient } from "@tanstack/react-query";
import { CheckCircle2, ExternalLink, Hourglass, Pencil } from "lucide-react";
import { useState } from "react";
import { Button } from "../../components/ui/Button";
import { t } from "../../i18n";
import { renameNode, type DeviceNode } from "./api";
import { cn } from "../../lib/cn";
import { dkeys, useNow } from "./hooks";
import { formatDate } from "./fleetModel";
import { emulatorUrl, formatAge } from "./model";
import { EmulatedBadge } from "./DevicesList";
import { StatusDot } from "./StatusDot";

/** Chip de sincronía en la cabecera (IUI-F1-11): usa `config_sync` del nodo, sin otra consulta. */
function SyncChip({ node }: { node: DeviceNode }) {
  if (!node.config_sync) return null;
  const alDia = node.config_sync === "in_sync";
  const Icono = alDia ? CheckCircle2 : Hourglass;
  return (
    <span
      data-testid="head-sync"
      className={cn(
        "inline-flex items-center gap-1 rounded-chip px-2 py-0.5 text-sm font-medium",
        alDia ? "bg-ok-bg text-ok-fg" : "bg-warn-bg text-warn-fg",
      )}
    >
      <Icono size={14} aria-hidden="true" />
      {t(alDia ? "devices.config.syncedBadge" : "devices.config.pendingBadge")}
    </span>
  );
}

function RenameForm({ node, initial, onDone }: { node: DeviceNode; initial: string; onDone: () => void }) {
  const cliente = useQueryClient();
  const [valor, setValor] = useState(initial);
  const guardar = useMutation({
    mutationFn: () => renameNode(node.node_id, valor.trim() || null),
    onSuccess: (nuevo) => {
      cliente.setQueryData(dkeys.node(node.node_id), nuevo);
      void cliente.invalidateQueries({ queryKey: dkeys.nodes });
      onDone();
    },
  });
  return (
    <form
      className="flex flex-wrap items-start gap-2"
      onSubmit={(e) => {
        e.preventDefault();
        guardar.mutate();
      }}
    >
      <label className="flex min-w-48 flex-1 flex-col gap-1 text-sm text-fg-2">
        {t("devices.rename.label")}
        <input
          autoFocus
          maxLength={80}
          value={valor}
          onChange={(e) => setValor(e.target.value)}
          aria-invalid={guardar.isError || undefined}
          className="h-(--control-h) rounded-control border border-border-strong bg-surface px-2 text-base text-fg"
        />
        <span className="text-xs">{guardar.isError ? t("devices.rename.error") : t("devices.rename.hint")}</span>
      </label>
      <div className="flex gap-2 pt-5">
        <Button type="submit" disabled={guardar.isPending}>
          {t("devices.rename.save")}
        </Button>
        <Button type="button" variant="ghost" onClick={onDone}>
          {t("devices.rename.cancel")}
        </Button>
      </div>
    </form>
  );
}

interface Props {
  node: DeviceNode;
  name: string;
  admin: boolean;
}

export function NodeStatusCard({ node, name, admin }: Props) {
  const ahora = useNow();
  const [editando, setEditando] = useState(false);
  return (
    <header className="flex flex-col gap-2 border-b border-border pb-3">
      {editando ? (
        <RenameForm node={node} initial={node.display_name ?? ""} onDone={() => setEditando(false)} />
      ) : (
        <div className="flex flex-wrap items-center gap-x-2 gap-y-1">
          <h2 className="min-w-0 text-lg font-semibold text-fg">{name}</h2>
          {admin ? (
            <Button variant="ghost" size="icon" aria-label={t("devices.head.rename")} onClick={() => setEditando(true)}>
              <Pencil size={14} aria-hidden="true" />
            </Button>
          ) : null}
          {admin && node.is_emulated ? <EmulatedBadge /> : null}
          <StatusDot node={node} />
          <SyncChip node={node} />
        </div>
      )}
      <ul className="num flex flex-wrap gap-x-4 gap-y-1 text-sm text-fg-2">
        <li>{t("devices.head.seen", { age: formatAge(node.last_seen_at, ahora) })}</li>
        {node.agent_version ? <li>{t("devices.head.version", { v: node.agent_version })}</li> : null}
        {typeof node.config_version === "number" ? (
          <li>{t("devices.head.configVersion", { n: node.config_version })}</li>
        ) : null}
        {typeof node.queue_depth === "number" ? <li>{t("devices.head.queue", { n: node.queue_depth })}</li> : null}
        {admin && node.cert_not_after ? (
          <li>{t("fleetOps.certs.until", { date: formatDate(node.cert_not_after) })}</li>
        ) : null}
      </ul>
      {admin && node.is_emulated && emulatorUrl ? (
        <a
          href={emulatorUrl}
          target="_blank"
          rel="noreferrer"
          className="inline-flex min-h-6 items-center gap-1 text-sm font-medium text-accent underline underline-offset-2"
        >
          {t("devices.emulatorLink")}
          <ExternalLink size={12} aria-hidden="true" />
        </a>
      ) : null}
    </header>
  );
}
