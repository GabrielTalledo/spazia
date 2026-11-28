// Lecturas y escrituras del registro y despliegue de modelos con los tipos generados de contracts/openapi (FE-64, FE-65, X-26).
// La URL prefirmada vive solo en memoria mientras se sube el archivo: nunca se guarda ni se muestra (SPEC-023 §2.4).
import { ApiError, getJson, withQuery, type GetOptions } from "../../api/http";
import type { components, operations } from "../../api/schema";
import { sendJson } from "../identity/http";

type Schemas = components["schemas"];
export type ModelVersion = Schemas["ModelVersion"];
export type ModelMetrics = Schemas["ModelMetrics"];
export type ModelDeployment = Schemas["ModelDeployment"];
export type ModelRollout = Schemas["ModelRollout"];
export type ArtifactUpload = Schemas["ArtifactUpload"];
export type DeploymentCreate = Schemas["ModelDeploymentCreate"];
type Registered = Schemas["ModelVersionRegistered"];
export type DeploymentPage = operations["listModelDeployments"]["responses"][200]["content"]["application/json"];

const VERSIONS = "/api/v1/model-versions";
const versionUrl = (id: string) => `${VERSIONS}/${encodeURIComponent(id)}`;

export const listVersions = (o?: GetOptions) => getJson<ModelVersion[]>(VERSIONS, o);
export const registerVersion = (body: ModelVersion) => sendJson<Registered>("POST", VERSIONS, body);
export const verifyArtifact = (id: string) => sendJson<ModelVersion>("POST", `${versionUrl(id)}/artifact/verify`);
export const setSignature = (id: string, signature: string) =>
  sendJson<ModelVersion>("PUT", `${versionUrl(id)}/signature`, { signature });
export const setMetrics = (id: string, metrics: ModelMetrics) =>
  sendJson<ModelVersion>("PUT", `${versionUrl(id)}/metrics`, metrics);
export const approveVersion = (id: string) => sendJson<ModelVersion>("POST", `${versionUrl(id)}/approve`);
export const retireVersion = (id: string) => sendJson<ModelVersion>("POST", `${versionUrl(id)}/retire`);

export const listDeployments = (cursor?: string, o?: GetOptions) =>
  getJson<DeploymentPage>(withQuery("/api/v1/model-deployments", { limit: 100, cursor }), o);
export const createDeployment = (body: DeploymentCreate) =>
  sendJson<ModelDeployment[]>("POST", "/api/v1/model-deployments", body);

const rolloutUrl = (id: string) => `/api/v1/model-rollouts/${encodeURIComponent(id)}`;
export const getRollout = (id: string, o?: GetOptions) => getJson<ModelRollout>(rolloutUrl(id), o);
export const abortRollout = (id: string) => sendJson<ModelRollout>("POST", `${rolloutUrl(id)}/abort`);

/** Bytes exactos que se firman: se guardan tal como llegan, sin volver a serializarlos (JCS, SPEC-023 §2.1 A). */
export async function fetchManifest(id: string): Promise<Blob> {
  const respuesta = await fetch(`${versionUrl(id)}/manifest`, { credentials: "same-origin", cache: "no-store" });
  if (!respuesta.ok) throw new ApiError(respuesta.status);
  return respuesta.blob();
}

/** Sube el archivo al permiso temporal; el navegador fija `content-length` y la suma declarada viaja en su cabecera. */
export async function uploadArtifact(permiso: ArtifactUpload, file: Blob): Promise<void> {
  const respuesta = await fetch(permiso.url, {
    method: permiso.method,
    headers: { "x-amz-checksum-sha256": permiso.headers["x-amz-checksum-sha256"] },
    body: file,
  });
  if (!respuesta.ok) throw new ApiError(respuesta.status);
}

/** Huella SHA-256 en hexadecimal, calculada en el navegador antes de registrar. */
export async function sha256Hex(file: Blob): Promise<string> {
  const resumen = await crypto.subtle.digest("SHA-256", await file.arrayBuffer());
  return Array.from(new Uint8Array(resumen), (b) => b.toString(16).padStart(2, "0")).join("");
}
