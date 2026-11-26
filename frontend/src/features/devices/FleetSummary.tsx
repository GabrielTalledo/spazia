// Franja de resumen de la flota (SPEC-009 R1, IUI-F1-02): en línea, sin señal, configuración por aplicar y cola total; solo lo que entrega la API.
import { useQueries } from "@tanstack/react-query";
import { t, type Key } from "../../i18n";
import { getNodeConfig, type DeviceNode } from "./api";
import { dkeys } from "./hooks";
import { linkState } from "./model";

export function FleetSummary({ nodes }: { nodes: DeviceNode[] }) {
  const sinSenal = nodes.filter((n) => linkState(n).attention).length;
  // Mismo criterio y misma consulta que la ficha: sincronía de la configuración (`in_sync`).
  const sincronia = useQueries({
    queries: nodes.map((n) => ({
      queryKey: dkeys.config(n.node_id),
      queryFn: ({ signal }: { signal: AbortSignal }) => getNodeConfig(n.node_id, { signal }),
      staleTime: 30_000,
    })),
  });
  const conocidas = sincronia.every((q) => q.data);
  const porAplicar = conocidas ? sincronia.filter((q) => q.data?.in_sync === false).length : null;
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
          <span className="text-sm text-fg-2">{t(clave)}</span>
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
