// Franja de resumen de la flota (SPEC-009 R1, IUI-F1-02): en línea, sin señal, configuración por aplicar y cola total; solo lo que entrega la API.
import { t, type Key } from "../../i18n";
import type { DeviceNode } from "./api";
import { inFleet } from "./fleetModel";
import { linkState } from "./model";

export function FleetSummary({ nodes: todos }: { nodes: DeviceNode[] }) {
  const nodes = inFleet(todos);
  const sinSenal = nodes.filter((n) => linkState(n).attention).length;
  // La sincronía viene en cada nodo (`config_sync`): ninguna consulta por nodo a la configuración (DLT-036).
  const conocidas = nodes.every((n) => n.config_sync);
  const porAplicar = conocidas ? nodes.filter((n) => n.config_sync === "pending").length : null;
  const cola = nodes.reduce((suma, n) => suma + (typeof n.queue_depth === "number" ? n.queue_depth : 0), 0);
  const celdas: [Key, number | null, boolean][] = [
    ["devices.summary.online", nodes.length - sinSenal, false],
    ["devices.summary.offline", sinSenal, sinSenal > 0],
    ["devices.summary.pending", porAplicar, false],
    ["devices.summary.queue", cola, false],
  ];
  return (
    <ul aria-label={t("devices.summary.label")} className="grid grid-cols-2 gap-(--gap) sm:grid-cols-4">
      {celdas.map(([clave, valor, alerta]) => (
        <li
          key={clave}
          className="flex items-baseline justify-between gap-2 rounded-card border border-border bg-surface px-(--pad-card) py-1.5"
        >
          <span className="flex min-w-0 flex-col">
            <span className="text-sm text-fg-2">{t(clave)}</span>
            {/* «—» no se deja sin explicar: los nodos aún no informan su configuración. */}
            {valor === null ? <span className="text-xs text-fg-3">{t("devices.summary.pendingUnknown")}</span> : null}
          </span>
          <span
            className={alerta ? "num text-base font-semibold text-critical-fg" : "num text-base font-semibold text-fg"}
          >
            {valor ?? "—"}
          </span>
        </li>
      ))}
    </ul>
  );
}
