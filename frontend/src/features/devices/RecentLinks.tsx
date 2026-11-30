// Últimas conexiones de la flota (SPEC-009 R1, H6 de la crítica de F6): nodos ordenados por su señal más reciente, con su estado
// en palabra y punto; se deriva de la lista de nodos que la vista ya carga, sin consultas nuevas.
import { Radio } from "lucide-react";
import { Link } from "react-router";
import { t } from "../../i18n";
import { Module } from "../notifications/parts";
import type { DeviceNode } from "./api";
import { useNow } from "./hooks";
import { formatAge, linkState } from "./model";
import { StatusDot } from "./StatusDot";

const MAX = 6;

export function RecentLinks({ nodes, names }: { nodes: DeviceNode[]; names: Map<string, string> }) {
  const ahora = useNow();
  const filas = [...nodes]
    .filter((n) => linkState(n).key !== "fleetOps.state.retired")
    .sort((a, b) => Date.parse(b.last_seen_at ?? "") - Date.parse(a.last_seen_at ?? "") || 0)
    .slice(0, MAX);
  return (
    <Module title={t("devices.links.title")} hint={t("devices.links.hint")} icon={Radio}>
      <ul className="flex flex-col divide-y divide-border">
        {filas.map((n) => {
          const enLinea = !linkState(n).attention;
          const edad = formatAge(n.last_seen_at, ahora);
          return (
            <li key={n.node_id} className="flex min-h-8 items-center gap-3 py-1 text-sm">
              <StatusDot node={n} compact className="shrink-0" />
              <Link
                to={`/ops/devices/${encodeURIComponent(n.node_id)}${window.location.search}`}
                className="min-w-0 flex-1 truncate font-medium text-fg underline-offset-2 hover:underline"
              >
                {names.get(n.node_id) ?? t("devices.sheet.label")}
              </Link>
              <span className="num shrink-0 text-xs text-fg-2">
                {n.last_seen_at ? t(enLinea ? "devices.links.online" : "devices.links.offline", { age: edad }) : edad}
              </span>
            </li>
          );
        })}
      </ul>
    </Module>
  );
}
