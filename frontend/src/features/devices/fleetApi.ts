// Gestión de la flota con los tipos generados de contracts/openapi (FE-52 a FE-57): solo el administrador.
// Las escrituras usan el ayudante con segundo factor: «totp_required» abre el diálogo y se reintenta (D-09).
import { getJson } from "../../api/http";
import type { components } from "../../api/schema";
import { sendJson } from "../identity/http";
import type { DeviceNode } from "./api";

type Schemas = components["schemas"];
export type { DeviceNode };
export type AgentDeployment = Schemas["AgentDeployment"];

const nodeUrl = (id: string) => `/api/v1/nodes/${encodeURIComponent(id)}`;

/** `null` retira la asignación vigente (FE-53). */
export const assignNode = (id: string, spaceId: string | null) =>
  sendJson<DeviceNode>("PUT", `${nodeUrl(id)}/assignment`, { space_id: spaceId });

/** La baja deja el nodo en «retired» y el servidor revoca su certificado (FE-53). */
export const retireNode = (id: string) => sendJson<DeviceNode>("PATCH", nodeUrl(id), { status: "retired" });

export const listDeployments = (o?: { signal?: AbortSignal }) =>
  getJson<{ items: AgentDeployment[] }>("/api/v1/agent-deployments", o);

export const createDeployment = (version: string, stages: string[][]) =>
  sendJson<AgentDeployment>("POST", "/api/v1/agent-deployments", { version, stages });
