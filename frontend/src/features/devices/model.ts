// Reglas de presentación de un nodo (SPEC-009 R1, R2, R14): nombre legible, estado de enlace y edad; nunca el identificador.
import { t, type Key } from "../../i18n";
import type { SpaceSummary } from "../../api/endpoints";
import type { DeviceNode } from "./api";

export type LinkTone = "ok" | "critical" | "nodata";
export interface LinkState {
  key: Key;
  tone: LinkTone;
  /** Los nodos que requieren atención van primero en la lista. */
  attention: boolean;
}

export function linkState(node: DeviceNode): LinkState {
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
  if (s < 90) return t("devices.age.seconds", { n: s });
  if (s < 5400) return t("devices.age.minutes", { n: Math.round(s / 60) });
  if (s < 129600) return t("devices.age.hours", { n: Math.round(s / 3600) });
  return t("devices.age.days", { n: Math.round(s / 86400) });
}

export const formatTime = (iso: string) =>
  new Date(iso).toLocaleString("es-PE", { day: "2-digit", month: "short", hour: "2-digit", minute: "2-digit" });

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
