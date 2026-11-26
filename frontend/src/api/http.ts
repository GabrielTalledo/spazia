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
