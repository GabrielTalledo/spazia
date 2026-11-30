// Reglas de presentación de un nodo (SPEC-009 R1, R2, R14): nombre legible, estado de enlace y edad; nunca el identificador.
import { registerMessages, t, type Key } from "../../i18n";
import { fleetMessages as fleetOpsMessages } from "../../i18n/es/fleet";
import type { SpaceSummary } from "../../api/endpoints";
import type { DeviceNode } from "./api";
import { formatDateTime } from "../../lib/datetime";

registerMessages(fleetOpsMessages);

export type LinkTone = "ok" | "critical" | "nodata";
export interface LinkState {
  key: Key;
  tone: LinkTone;
  /** Los nodos que requieren atención van primero en la lista. */
  attention: boolean;
}

export function linkState(node: DeviceNode): LinkState {
  // Un nodo dado de baja no está «sin señal»: ya no se espera que publique (R1).
  if (node.status === "retired") return { key: "fleetOps.state.retired", tone: "nodata", attention: false };
  if (node.quarantine_state === "cut") return { key: "devices.state.cut", tone: "nodata", attention: true };
  if (node.quarantine_state === "quarantined")
    return { key: "devices.state.quarantined", tone: "nodata", attention: true };
  if (node.online) return { key: "devices.state.online", tone: "ok", attention: false };
  return { key: "devices.state.offline", tone: "critical", attention: true };
}

/** «Nodo de <espacio> N» con N el orden dentro del espacio, cuando no hay nombre asignado (R2). */
export function nodeNames(nodes: DeviceNode[], spaces: SpaceSummary[]): Map<string, string> {
  const contador = new Map<string, number>();
  const nombres = new Map<string, string>();
  for (const nodo of nodes) {
    const clave = nodo.space_id ?? "";
    const n = (contador.get(clave) ?? 0) + 1;
    contador.set(clave, n);
    const propio = nodo.display_name?.trim();
    const espacio = spaces.find((s) => s.space_id === nodo.space_id)?.name;
    nombres.set(
      nodo.node_id,
      propio || (espacio ? t("devices.name.default", { space: espacio, n }) : t("devices.name.unassigned", { n })),
    );
  }
  return nombres;
}

export function formatAge(iso: string | null | undefined, ahora: number): string {
  if (!iso) return t("devices.age.never");
  const s = Math.max(0, Math.round((ahora - new Date(iso).getTime()) / 1000));
  if (s < 10) return t("devices.age.now");
  if (s < 60) return t("devices.age.seconds", { n: s });
  if (s < 5400) return t("devices.age.minutes", { n: Math.round(s / 60) });
  if (s < 129600) return t("devices.age.hours", { n: Math.round(s / 3600) });
  return t("devices.age.days", { n: Math.round(s / 86400) });
}

export const formatTime = (iso: string) => formatDateTime(iso);

/** Ordena primero lo que requiere atención y luego por nombre (diseño §3). */
export function sortNodes(nodes: DeviceNode[], names: Map<string, string>): DeviceNode[] {
  return [...nodes].sort(
    (a, b) =>
      Number(linkState(b).attention) - Number(linkState(a).attention) ||
      (names.get(a.node_id) ?? "").localeCompare(names.get(b.node_id) ?? "", "es"),
  );
}

/** Dirección de la interfaz del emulador declarada en la compilación; ausente en producción (R13). */
export const emulatorUrl: string | undefined =
  (import.meta.env.VITE_EMULATOR_UI_URL as string | undefined) || undefined;

export type SortKey = "status" | "name" | "space" | "version" | "lastSeen" | "queue" | "config";
export type SortDir = "asc" | "desc";
export const QUEUE_HIGH = 1000;

/** Orden por columna elegida; «estado» conserva el orden de atención primero (diseño §3). */
export function sortBy(
  nodes: DeviceNode[],
  names: Map<string, string>,
  spaceNames: Map<string, string>,
  key: SortKey,
  dir: SortDir,
): DeviceNode[] {
  const nombre = (n: DeviceNode) => names.get(n.node_id) ?? "";
  const lectores: Record<SortKey, (n: DeviceNode) => string | number> = {
    status: (n) => Number(linkState(n).attention),
    name: nombre,
    space: (n) => spaceNames.get(n.space_id ?? "") ?? "",
    version: (n) => n.agent_version ?? "",
    lastSeen: (n) => (n.last_seen_at ? new Date(n.last_seen_at).getTime() : 0),
    queue: (n) => n.queue_depth ?? -1,
    config: (n) => (typeof n.config_version === "number" ? 1 : 0),
  };
  const valor = lectores[key];
  const signo = dir === "asc" ? 1 : -1;
  return [...nodes].sort((a, b) => {
    const va = valor(a);
    const vb = valor(b);
    const c =
      typeof va === "number" && typeof vb === "number"
        ? va - vb
        : String(va).localeCompare(String(vb), "es", { numeric: true });
    return (key === "status" ? -c : c) * signo || nombre(a).localeCompare(nombre(b), "es");
  });
}
