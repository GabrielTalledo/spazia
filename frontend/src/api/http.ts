// Cliente HTTP mínimo (RNF-03, D-08): JSON con cookie de sesión y revalidación con ETag, para que el sondeo cueste un 304 sin cuerpo.
const MAX_ENTRADAS = 100;
const cache = new Map<string, { etag: string; cuerpo: unknown }>();

/** Error de la API; `status` permite tratar 404 y 403 igual (INV-05, R7) y no reintentar los 4xx. */
export class ApiError extends Error {
  readonly status: number;
  constructor(status: number) {
    super(`api_error_${status}`);
    this.status = status;
  }
}

export interface GetOptions {
  signal?: AbortSignal;
}

/** GET tipado: con ETag guardado envía If-None-Match y, ante 304, devuelve el cuerpo conservado. */
export async function getJson<T>(url: string, { signal }: GetOptions = {}): Promise<T> {
  const previo = cache.get(url);
  const headers: Record<string, string> = { Accept: "application/json" };
  if (previo) headers["If-None-Match"] = previo.etag;
  const respuesta = await fetch(url, { headers, credentials: "same-origin", signal });
  if (respuesta.status === 304 && previo) return previo.cuerpo as T;
  if (!respuesta.ok) throw new ApiError(respuesta.status);
  const cuerpo = (await respuesta.json()) as T;
  const etag = respuesta.headers.get("ETag");
  if (etag) {
    cache.delete(url);
    cache.set(url, { etag, cuerpo });
    if (cache.size > MAX_ENTRADAS) cache.delete(cache.keys().next().value as string);
  }
  return cuerpo;
}

/** Descarta los ETag guardados (cambio de sesión o pruebas). */
export const clearEtags = () => cache.clear();

export function withQuery(path: string, params: Record<string, string | number | undefined>): string {
  const consulta = new URLSearchParams();
  for (const [clave, valor] of Object.entries(params)) if (valor !== undefined) consulta.set(clave, String(valor));
  const texto = consulta.toString();
  return texto ? `${path}?${texto}` : path;
}

/** Problema RFC 9457 tal como llega; la interfaz traduce `code` con el catálogo y nunca muestra el texto crudo. */
export interface ProblemBody {
  title?: string;
  status?: number;
  detail?: string;
  code?: string;
  errors?: { field: string; message: string }[];
}

/** Rechazo de una escritura con su problema RFC 9457. */
export class ProblemError extends ApiError {
  readonly problem: ProblemBody;
  constructor(status: number, problem: ProblemBody) {
    super(status);
    this.problem = problem;
  }
}

const CSRF_KEY = "spazia.csrf";
let csrfMemoria = "";

/**
 * Token anti-CSRF de la pestaña (SPEC-003 R9, SPEC-005 R5): el nombre de la cabecera es `X-CSRF-Token` [SUPUESTO de SPEC-005];
 * hasta que la sesión real emita el suyo, cada pestaña genera uno aleatorio y lo conserva mientras viva.
 */
export function csrfToken(): string {
  if (csrfMemoria) return csrfMemoria;
  try {
    csrfMemoria = sessionStorage.getItem(CSRF_KEY) ?? "";
  } catch {
    csrfMemoria = "";
  }
  if (!csrfMemoria) {
    csrfMemoria = crypto.randomUUID();
    try {
      sessionStorage.setItem(CSRF_KEY, csrfMemoria);
    } catch {
      // Sin almacenamiento de sesión el token vive solo en memoria.
    }
  }
  return csrfMemoria;
}

export type ErrorFactory = (status: number, problem: ProblemBody) => Error;

/** Escritura JSON con cookie de sesión y `X-CSRF-Token`; ante un rechazo lanza el error que fabrique la *feature*. */
export async function sendJson<T>(
  method: "POST" | "PUT" | "PATCH" | "DELETE",
  url: string,
  body?: unknown,
  toError: ErrorFactory = (status, problem) => new ProblemError(status, problem),
): Promise<T> {
  const headers: Record<string, string> = { Accept: "application/json", "X-CSRF-Token": csrfToken() };
  if (body !== undefined) headers["Content-Type"] = "application/json";
  const respuesta = await fetch(url, {
    method,
    headers,
    credentials: "same-origin",
    body: body === undefined ? undefined : JSON.stringify(body),
  });
  if (!respuesta.ok) {
    const problema = (await respuesta.json().catch(() => ({}))) as ProblemBody;
    throw toError(respuesta.status, problema);
  }
  if (respuesta.status === 204) return undefined as T;
  return (await respuesta.json().catch(() => ({}))) as T;
}
