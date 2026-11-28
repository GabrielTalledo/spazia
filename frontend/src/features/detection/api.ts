// Lecturas y escrituras de la vista de detección con los tipos generados de contracts/openapi (SPEC-024 §2.1 D).
// La imagen de la vista instantánea llega como Blob y nunca se guarda: ni caché HTTP, ni almacenamiento, ni registros (INV-07).
import { ApiError, csrfToken, getJson, sendJson, withQuery, type GetOptions, type ProblemBody } from "../../api/http";
import type { components } from "../../api/schema";

type Schemas = components["schemas"];
export type ZoneSet = Schemas["ZoneSet"];
export type ZoneSetCreate = Schemas["ZoneSetCreate"];
export type SnapshotRequest = Schemas["SnapshotRequest"];
export type SnapshotReason = SnapshotRequest["reason"];
export type SnapshotQuota = Schemas["SnapshotQuota"];
export type Campaign = Schemas["ValidationCampaign"];
export type CampaignCreate = Schemas["ValidationCampaignCreate"];
export type Session = Schemas["ValidationSession"];
export type ManualCount = Schemas["ManualCount"];
export type CountQuality = Schemas["CountQuality"];

/** Rechazo de la API con su problema RFC 9457 y, ante 429, la espera en segundos. */
export class DetectionError extends ApiError {
  readonly problem: ProblemBody;
  readonly retryAfterS: number | null;
  constructor(status: number, problem: ProblemBody, retryAfterS: number | null = null) {
    super(status);
    this.problem = problem;
    this.retryAfterS = retryAfterS;
  }
}

const enc = encodeURIComponent;
const spaceUrl = (spaceId: string) => `/api/v1/spaces/${enc(spaceId)}`;
const send = <T>(method: "POST" | "PUT", url: string, body?: unknown) =>
  sendJson<T>(method, url, body, (status, problem) => new DetectionError(status, problem));

export const listZoneVersions = (spaceId: string, o?: GetOptions) =>
  getJson<{ items: ZoneSet[]; next_cursor?: string | null }>(withQuery(`${spaceUrl(spaceId)}/zones/versions`, {}), o);
export const createZoneVersion = (spaceId: string, body: ZoneSetCreate) =>
  send<ZoneSet>("POST", `${spaceUrl(spaceId)}/zones`, body);

export const getSnapshotQuota = (spaceId: string, o?: GetOptions) =>
  getJson<SnapshotQuota>(`${spaceUrl(spaceId)}/snapshots/quota`, o);

/** Pide la imagen censurada; la respuesta queda solo en memoria y sin caché del navegador (R9). */
export async function captureSnapshot(
  spaceId: string,
  nodeId: string,
  body: SnapshotRequest,
  signal?: AbortSignal,
): Promise<Blob> {
  const respuesta = await fetch(`${spaceUrl(spaceId)}/nodes/${enc(nodeId)}/snapshots`, {
    method: "POST",
    headers: { Accept: "image/jpeg", "Content-Type": "application/json", "X-CSRF-Token": csrfToken() },
    credentials: "same-origin",
    cache: "no-store",
    body: JSON.stringify(body),
    signal,
  });
  if (!respuesta.ok) {
    const problema = (await respuesta.json().catch(() => ({}))) as ProblemBody;
    const espera = Number(respuesta.headers.get("Retry-After"));
    throw new DetectionError(respuesta.status, problema, Number.isFinite(espera) && espera > 0 ? espera : null);
  }
  return respuesta.blob();
}

const campaignsUrl = (spaceId: string) => `${spaceUrl(spaceId)}/validation-campaigns`;
export const listCampaigns = (spaceId: string, o?: GetOptions) =>
  getJson<{ items: Campaign[] }>(campaignsUrl(spaceId), o);
export const createCampaign = (spaceId: string, body: CampaignCreate) =>
  send<Campaign>("POST", campaignsUrl(spaceId), body);
export const cancelCampaign = (spaceId: string, campaignId: string) =>
  send<unknown>("POST", `${campaignsUrl(spaceId)}/${enc(campaignId)}/cancel`);
export const setManualCount = (spaceId: string, campaignId: string, sessionId: string, body: ManualCount) =>
  send<Session>("PUT", `${campaignsUrl(spaceId)}/${enc(campaignId)}/sessions/${enc(sessionId)}/manual-count`, body);

export const getCountQuality = (spaceId: string, from: string, to: string, nodeId?: string, o?: GetOptions) =>
  getJson<{ items: CountQuality[] }>(withQuery(`${spaceUrl(spaceId)}/count-quality`, { from, to, node_id: nodeId }), o);
