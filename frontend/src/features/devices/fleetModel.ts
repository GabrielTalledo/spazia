// Reglas puras de la flota (FE-57, FE-60): versión más reciente, nodos desactualizados, etapas de una actualización y estados.
import type { BadgeTone } from "../../components/ui/Badge";
import type { Key } from "../../i18n";
import type { AgentDeployment, DeviceNode } from "./fleetApi";
import { linkState } from "./model";

export const VERSION_FORMAT = /^\d+\.\d+\.\d+$/;

/** Compara versiones numéricas «1.4.2»; las que no tienen ese formato se consideran la más antigua. */
export function compareVersions(a: string, b: string): number {
  const partes = (v: string) => (VERSION_FORMAT.test(v) ? v.split(".").map(Number) : [-1, -1, -1]);
  const [pa, pb] = [partes(a), partes(b)];
  for (let i = 0; i < 3; i += 1) if (pa[i] !== pb[i]) return pa[i] - pb[i];
  return 0;
}

/** Los nodos dados de baja no cuentan en la salud ni en las actualizaciones. */
export const inFleet = (nodes: DeviceNode[]) => nodes.filter((n) => n.status !== "retired");

export function latestVersion(nodes: DeviceNode[]): string | null {
  const versiones = inFleet(nodes).flatMap((n) => (n.agent_version ? [n.agent_version] : []));
  return versiones.length ? versiones.reduce((a, b) => (compareVersions(a, b) >= 0 ? a : b)) : null;
}

export function fleetHealth(nodes: DeviceNode[]) {
  const flota = inFleet(nodes);
  const ultima = latestVersion(nodes);
  return {
    total: flota.length,
    online: flota.filter((n) => !linkState(n).attention).length,
    alarm: flota.filter((n) => linkState(n).attention).length,
    outdated: flota.filter((n) => ultima && n.agent_version && compareVersions(n.agent_version, ultima) < 0).length,
    pending: flota.filter((n) => n.config_sync === "pending").length,
  };
}

/** Reparte los nodos en etapas de tamaño fijo; la última lleva el resto. */
export function toStages(ids: string[], size: number): string[][] {
  const tam = Math.max(1, Math.floor(size));
  const etapas: string[][] = [];
  for (let i = 0; i < ids.length; i += tam) etapas.push(ids.slice(i, i + tam));
  return etapas;
}

export const DEPLOY_STATE: Record<AgentDeployment["state"], { key: Key; tone: BadgeTone }> = {
  created: { key: "fleet.jobs.state.created", tone: "nodata" },
  in_progress: { key: "fleet.jobs.state.in_progress", tone: "accent" },
  succeeded: { key: "fleet.jobs.state.succeeded", tone: "ok" },
  aborted: { key: "fleet.jobs.state.aborted", tone: "critical" },
  failed: { key: "fleet.jobs.state.failed", tone: "critical" },
  awaiting_promotion: { key: "fleet.jobs.state.awaiting_promotion", tone: "warn" },
};
