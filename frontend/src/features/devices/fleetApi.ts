// Gestión de la flota con los tipos generados de contracts/openapi (FE-52 a FE-60): baja, certificados, etapas, salud y modos.
// Las escrituras usan el ayudante con segundo factor: «totp_required» abre el diálogo y se reintenta (D-09).
import { getJson, withQuery, type GetOptions } from "../../api/http";
import type { components } from "../../api/schema";
import { sendJson } from "../identity/http";
import type { DeviceNode } from "./api";

type Schemas = components["schemas"];
export type { DeviceNode };
export type AgentDeployment = Schemas["AgentDeployment"];
export type NodeCertificate = Schemas["NodeCertificate"];
export type CertificateRotation = Schemas["CertificateRotation"];
export type FleetHealth = Schemas["FleetHealth"];
export type NodeMode = Schemas["NodeModeChange"]["mode"];
export type NodeModeState = Schemas["NodeModeState"];
export type SpaceModeResult = Schemas["SpaceModeResult"];
export type NodeModeProfile = Schemas["NodeModeProfile"];
export type NodeModeProfileWrite = Schemas["NodeModeProfileWrite"];
export type FleetGroup = NonNullable<DeviceNode["fleet_group"]>;

const nodeUrl = (id: string) => `/api/v1/nodes/${encodeURIComponent(id)}`;
const deploymentUrl = (id: string) => `/api/v1/agent-deployments/${encodeURIComponent(id)}`;

/** `null` retira la asignación vigente (FE-53). */
export const assignNode = (id: string, spaceId: string | null) =>
  sendJson<DeviceNode>("PUT", `${nodeUrl(id)}/assignment`, { space_id: spaceId });

/** Baja definitiva: revoca el certificado y desasigna (R1); exige segundo factor. */
export const decommissionNode = (id: string, reason: string) =>
  sendJson<DeviceNode>("POST", `${nodeUrl(id)}/decommission`, { reason });

export const setFleetGroup = (id: string, group: FleetGroup) =>
  sendJson<DeviceNode>("PATCH", nodeUrl(id), { fleet_group: group });

export const listDeployments = (o?: GetOptions) =>
  getJson<{ items: AgentDeployment[] }>("/api/v1/agent-deployments", o);
export const getDeployment = (id: string, o?: GetOptions) => getJson<AgentDeployment>(deploymentUrl(id), o);

/** Sin `stages`, el servidor usa el grupo piloto y luego el resto (R8). */
export const createDeployment = (version: string, stages: string[][] | undefined, promotion: "auto" | "manual") =>
  sendJson<AgentDeployment>("POST", "/api/v1/agent-deployments", { version, stages, promotion });
export const promoteDeployment = (id: string) => sendJson<AgentDeployment>("POST", `${deploymentUrl(id)}/promote`);
export const abortDeployment = (id: string) => sendJson<AgentDeployment>("POST", `${deploymentUrl(id)}/abort`);

export const listFleetCertificates = (days: number, o?: GetOptions) =>
  getJson<{ items: NodeCertificate[]; next_cursor?: string | null }>(
    withQuery("/api/v1/fleet/certificates", { expiring_within_days: days, limit: 100 }),
    o,
  );
export const listNodeCertificates = (id: string, o?: GetOptions) =>
  getJson<{ items: NodeCertificate[] }>(`${nodeUrl(id)}/certificates`, o);
export const rotateCertificate = (id: string) =>
  sendJson<CertificateRotation>("POST", `${nodeUrl(id)}/certificate/rotate`);
export const getRotation = (nodeId: string, rotationId: string, o?: GetOptions) =>
  getJson<CertificateRotation>(`${nodeUrl(nodeId)}/certificate-rotations/${encodeURIComponent(rotationId)}`, o);

export const getFleetHealth = (o?: GetOptions) => getJson<FleetHealth>("/api/v1/fleet/health", o);

export const setNodeMode = (id: string, mode: NodeMode) =>
  sendJson<NodeModeState>("PUT", `${nodeUrl(id)}/mode`, { mode });
export const setSpaceMode = (spaceId: string, mode: NodeMode) =>
  sendJson<SpaceModeResult>("PUT", `/api/v1/spaces/${encodeURIComponent(spaceId)}/mode`, { mode });
export const listModeProfiles = (o?: GetOptions) => getJson<NodeModeProfile[]>("/api/v1/node-mode-profiles", o);
export const updateModeProfile = (mode: NodeMode, body: NodeModeProfileWrite) =>
  sendJson<NodeModeProfile>("PUT", `/api/v1/node-mode-profiles/${mode}`, body);
