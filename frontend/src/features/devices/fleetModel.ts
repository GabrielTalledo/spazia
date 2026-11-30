// Reglas puras de la flota (FE-57, FE-60): versión más reciente, nodos desactualizados, etapas de una actualización y estados.
import type { BadgeTone } from "../../components/ui/Badge";
import type { StatusTone } from "../../components/ui/StatusPill";
import { t, type Key } from "../../i18n";
import type { Stage, StageTone } from "../models/StageChain";
import type { AgentDeployment, CertificateRotation, DeviceNode, FleetHealth, NodeCertificate } from "./fleetApi";
import { formatAge, linkState } from "./model";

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

export const HEALTH_COUNTS = [
  "total",
  "online",
  "offline",
  "with_alarm",
  "outdated_agent",
  "cert_expiring",
  "quarantined",
  "maintenance",
] as const;
export type HealthCounts = Record<(typeof HEALTH_COUNTS)[number], number>;

/** Lo que los totales del servidor suman por encima de sus filas por espacio: los nodos que no están en ninguno. */
export function unassignedCounts(h: FleetHealth): HealthCounts | null {
  const resto = Object.fromEntries(
    HEALTH_COUNTS.map((c) => [c, Math.max(0, h[c] - h.by_space.reduce((suma, fila) => suma + fila[c], 0))]),
  ) as HealthCounts;
  return resto.total > 0 ? resto : null;
}

/** Antigüedad del cálculo: por debajo de 10 s se dice «recién», no «hace 0 s». */
export const computedText = (iso: string, now: number) =>
  now - Date.parse(iso) < 10_000
    ? t("fleetOps.health.justNow")
    : t("fleetOps.health.computed", { age: formatAge(iso, now) });

/** Etapas terminadas de una actualización; la completada las tiene todas aunque no detalle cada una. */
export function stageProgress(d: AgentDeployment): { done: number; total: number } {
  const total = d.stages.length;
  const done = d.state === "succeeded" ? total : d.stages.filter((e) => e.status === "succeeded").length;
  return { done, total };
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

export const formatDate = (iso: string) =>
  new Date(iso).toLocaleDateString("es-PE", { day: "2-digit", month: "short", year: "numeric" });

/** Umbrales de aviso de FE-54: crítico a 7 días o menos, aviso a 30. */
export const certTone = (days: number): StatusTone => (days <= 7 ? "alert" : days <= 30 ? "warn" : "ok");

export function leftText(days: number): string {
  if (days <= 0) return t("fleetOps.certs.expired");
  return days === 1 ? t("fleetOps.certs.dayLeft") : t("fleetOps.certs.daysLeft", { n: days });
}

export const isFinished = (s: AgentDeployment["state"]) => s === "succeeded" || s === "aborted" || s === "failed";

type NodeStatus = NonNullable<AgentDeployment["nodes"]>[number]["status"];
export const NODE_TONE: Record<NodeStatus, StatusTone> = {
  sent: "nodata",
  executing: "warn",
  active: "ok",
  failed: "alert",
  rejected: "alert",
  expired: "alert",
  aborted: "nodata",
};

type StageStatus = NonNullable<AgentDeployment["stages"][number]["status"]>;
const STAGE_KEY: Record<StageStatus, Key> = {
  pending: "fleetOps.deploy.stage.pending",
  in_progress: "fleetOps.deploy.stage.inProgress",
  succeeded: "fleetOps.deploy.stage.succeeded",
  failed: "fleetOps.deploy.stage.failed",
  aborted: "fleetOps.deploy.stage.aborted",
};
const STAGE_TONE: Record<StageStatus, StageTone> = {
  pending: "idle",
  in_progress: "active",
  succeeded: "ok",
  failed: "critical",
  aborted: "critical",
};

export function deploymentStages(d: AgentDeployment): Stage[] {
  return d.stages.map((e) => {
    const estado: StageStatus = e.status ?? "pending";
    return {
      id: String(e.stage),
      title: t("fleetOps.deploy.stage", { n: e.stage }),
      state: t(STAGE_KEY[estado] ?? "fleetOps.deploy.stage.pending"),
      tone: STAGE_TONE[estado],
      detail: t("fleetOps.deploy.stageCount", {
        total: e.total_count ?? e.node_ids.length,
        failed: e.failed_count ?? 0,
      }),
    };
  });
}

// Los valores del contrato se traducen a claves del catálogo con mapas explícitos; uno desconocido cae en el texto genérico.
type RevokeReason = NonNullable<NodeCertificate["revoke_reason"]>;
const REVOKE_KEY: Record<RevokeReason, Key> = {
  rotated: "fleetOps.certs.reason.rotated",
  decommissioned: "fleetOps.certs.reason.decommissioned",
  rotation_failed: "fleetOps.certs.reason.rotationFailed",
  compromised: "fleetOps.certs.reason.compromised",
};
export const revokeReasonKey = (r: RevokeReason): Key => REVOKE_KEY[r] ?? "fleetOps.certs.reason.other";

type RotationCode = NonNullable<CertificateRotation["failure_code"]>;
const ROTATION_CODE_KEY: Record<RotationCode, Key> = {
  csr_invalid: "fleetOps.rotation.code.csrInvalid",
  connect_failed: "fleetOps.rotation.code.connectFailed",
  timeout: "fleetOps.rotation.code.noAnswer",
  issue_failed: "fleetOps.rotation.code.issueFailed",
};
export const rotationCodeKey = (c: RotationCode): Key => ROTATION_CODE_KEY[c] ?? "fleetOps.rotation.code.other";

type AbortReason = NonNullable<AgentDeployment["abort_reason"]>;
const ABORT_KEY: Record<AbortReason, Key> = {
  failure_ratio: "fleetOps.deploy.reason.failureRatio",
  manual: "fleetOps.deploy.reason.manual",
  timeout: "fleetOps.deploy.reason.noAnswer",
};
export const abortReasonKey = (r: AbortReason): Key => ABORT_KEY[r] ?? "fleetOps.deploy.reason.other";
