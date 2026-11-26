// Lecturas y escrituras de espacios y fotos con los tipos generados de contracts/openapi (FE-80, FE-105, ADR-0013, X-26).
import type { components } from "../../api/schema";
import { ApiError, getJson, type GetOptions } from "../../api/http";

type Schemas = components["schemas"];
export type Space = Schemas["Space"];
export type SpaceWrite = Schemas["SpaceWrite"];
export type SpaceKind = SpaceWrite["kind"];
export type SpaceStatus = NonNullable<SpaceWrite["status"]>;
export type Photo = Schemas["Photo"];
export type PhotoUploadRequest = Schemas["PhotoUploadRequest"];
export type PhotoUpload = Schemas["PhotoUpload"];
export type Problem = Schemas["Problem"];

/** Error de escritura con el problema del servidor (RFC 9457: 409 por versión, 422 campo a campo). */
export class WriteError extends ApiError {
  readonly problem: Partial<Problem>;
  constructor(status: number, problem: Partial<Problem>) {
    super(status);
    this.problem = problem;
  }
}

export async function send<T>(method: string, url: string, body?: unknown): Promise<T> {
  const respuesta = await fetch(url, {
    method,
    headers: { Accept: "application/json", ...(body === undefined ? {} : { "Content-Type": "application/json" }) },
    credentials: "same-origin",
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  if (!respuesta.ok) {
    const problema = (await respuesta.json().catch(() => ({}))) as Partial<Problem>;
    throw new WriteError(respuesta.status, problema);
  }
  return (await respuesta.json().catch(() => ({}))) as T;
}

export const spaceUrl = (id: string) => `/api/v1/spaces/${encodeURIComponent(id)}`;

export const createSpace = (body: SpaceWrite) => send<Space>("POST", "/api/v1/spaces", body);
export const updateSpace = (id: string, body: Partial<SpaceWrite>) => send<Space>("PATCH", spaceUrl(id), body);

export const listPhotos = (id: string, o?: GetOptions) => getJson<Photo[]>(`${spaceUrl(id)}/photos`, o);
export const deletePhoto = (id: string, photoId: string) =>
  send<unknown>("DELETE", `${spaceUrl(id)}/photos/${encodeURIComponent(photoId)}`);

export const MAX_PHOTO_BYTES = 10 * 1024 * 1024;
export const PHOTO_TYPES = ["image/jpeg", "image/png"] as const;

/** Etapa visible de la subida en dos pasos (ADR-0013). */
export type UploadStage = "requesting" | "uploading" | "confirming";

/** Pide la URL prefirmada, sube el archivo tal cual con sus cabeceras firmadas y confirma; devuelve la foto en proceso. */
export async function uploadPhoto(id: string, file: File, altText: string, onStage: (s: UploadStage) => void) {
  onStage("requesting");
  const pedido: PhotoUploadRequest = {
    content_type: file.type as PhotoUploadRequest["content_type"],
    size_bytes: file.size,
    alt_text: altText,
  };
  const permiso = await send<PhotoUpload>("POST", `${spaceUrl(id)}/photo-uploads`, pedido);
  onStage("uploading");
  const subida = await fetch(permiso.upload_url, { method: "PUT", headers: permiso.upload_headers, body: file });
  if (!subida.ok) throw new WriteError(subida.status, {});
  onStage("confirming");
  return send<Photo>("POST", `${spaceUrl(id)}/photos/${encodeURIComponent(permiso.space_photo_id)}/confirm`);
}
