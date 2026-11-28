// Reglas de presentación de modelos y despliegues (SPEC-023 R4, R11, R13): requisitos para aprobar, agrupación del historial
// por despliegue, versión vigente por nodo y destinos de reversión. Sin React para poder probarlas.
import type { BadgeTone } from "../../components/ui/Badge";
import type { Key } from "../../i18n";
import type { ModelDeployment, ModelRollout, ModelVersion } from "./api";

export const MAX_BYTES = 104_857_600;
export const SIGNATURE_FORMAT = /^[A-Za-z0-9+/]{86}==$/;
export const NAME_FORMAT = /^[a-z0-9_-]{1,40}$/;
export const SEMVER_FORMAT = /^[0-9]+\.[0-9]+\.[0-9]+$/;
export const HASH_FORMAT = /^[0-9a-f]{64}$/;

export type Missing = "file" | "signature" | "metrics";

/** Lo que falta para poder aprobar; la base rechaza lo mismo (R4). */
export function missingForApproval(v: ModelVersion): Missing[] {
  const falta: Missing[] = [];
  if (v.artifact_status !== "verified") falta.push("file");
  if (v.signature_status !== "valid") falta.push("signature");
  if (!v.metrics) falta.push("metrics");
  return falta;
}

export const STATUS_TONE: Record<ModelVersion["status"], BadgeTone> = {
  candidate: "warn",
  approved: "ok",
  retired: "nodata",
};

export const DEPLOYMENT_TONE: Record<ModelDeployment["status"], BadgeTone> = {
  pending: "nodata",
  deploying: "accent",
  active: "ok",
  failed: "critical",
  rolled_back: "warn",
  superseded: "outline",
  rejected: "critical",
  expired: "warn",
  aborted: "nodata",
};

export const ROLLOUT_TONE: Record<ModelRollout["state"], BadgeTone> = {
  canary: "accent",
  rolling: "accent",
  succeeded: "ok",
  aborted: "warn",
  failed: "critical",
};

export const isOpen = (state: ModelRollout["state"]) => state === "canary" || state === "rolling";
export const isRunning = (d: ModelDeployment) => d.status === "pending" || d.status === "deploying";

const CODES = [
  "unsigned_manifest",
  "signature_invalid",
  "hash_mismatch",
  "counter_not_monotonic",
  "kind_mismatch",
  "target_mismatch",
  "agent_too_old",
  "rollback_not_previous",
  "download_failed",
  "smoke_failed",
  "health_timeout",
  "rolled_back",
] as const;

/** Código del nodo traducido al catálogo; lo desconocido nunca se muestra crudo. */
export function resultKey(code: string | null | undefined): Key | null {
  if (!code) return null;
  const conocido = CODES.find((c) => c === code);
  return conocido ? `models.code.${conocido}` : "models.code.other";
}

const when = (d: ModelDeployment) => (d.requested_at ? Date.parse(d.requested_at) : 0);
const newestFirst = (a: ModelDeployment, b: ModelDeployment) => when(b) - when(a);

export interface RolloutSummary {
  rolloutId: string;
  versionId: string;
  operation: NonNullable<ModelDeployment["operation"]>;
  requestedAt?: string;
  deployments: ModelDeployment[];
}

/** El historial llega por nodo: se agrupa por despliegue escalonado, el más reciente primero. */
export function groupRollouts(items: ModelDeployment[]): RolloutSummary[] {
  const grupos = new Map<string, RolloutSummary>();
  for (const d of [...items].sort(newestFirst)) {
    if (!d.rollout_id) continue;
    const grupo = grupos.get(d.rollout_id);
    if (grupo) grupo.deployments.push(d);
    else
      grupos.set(d.rollout_id, {
        rolloutId: d.rollout_id,
        versionId: d.model_version_id,
        operation: d.operation ?? "deploy_model",
        requestedAt: d.requested_at,
        deployments: [d],
      });
  }
  return [...grupos.values()];
}

/** Resumen de una fila del historial: en curso, con fallas o completado según sus nodos. */
export function summaryState(deployments: ModelDeployment[]): ModelRollout["state"] {
  if (deployments.some(isRunning)) return "rolling";
  if (deployments.some((d) => d.status === "aborted" || d.status === "expired")) return "aborted";
  if (deployments.some((d) => d.status === "failed" || d.status === "rejected" || d.status === "rolled_back"))
    return "failed";
  return "succeeded";
}

/** Versión vigente en cada nodo según el historial cargado. */
export function activeByNode(items: ModelDeployment[]): Map<string, ModelDeployment> {
  const vigentes = new Map<string, ModelDeployment>();
  for (const d of [...items].sort(newestFirst))
    if (d.status === "active" && !vigentes.has(d.node_id)) vigentes.set(d.node_id, d);
  return vigentes;
}

/** Destinos de reversión de una versión: nodos que la usan agrupados por la versión que tenían justo antes (R11). */
export function rollbackTargets(items: ModelDeployment[], versionId: string): Map<string, string[]> {
  const destinos = new Map<string, string[]>();
  for (const [nodeId, actual] of activeByNode(items)) {
    if (actual.model_version_id !== versionId) continue;
    const anterior = items
      .filter((d) => d.node_id === nodeId && d.status === "superseded" && d.model_version_id !== versionId)
      .sort(newestFirst)[0];
    if (!anterior) continue;
    destinos.set(anterior.model_version_id, [...(destinos.get(anterior.model_version_id) ?? []), nodeId]);
  }
  return destinos;
}

export const versionName = (v: ModelVersion) => `${v.name} ${v.version}`;

export const sortVersions = (versions: ModelVersion[]) =>
  [...versions].sort((a, b) => (b.counter ?? 0) - (a.counter ?? 0));
