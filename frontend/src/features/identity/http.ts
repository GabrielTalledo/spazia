// Escrituras a la API con la defensa que fija el núcleo (R5, SPEC-003 R9): el valor anti-CSRF de la cookie legible
// `XSRF-TOKEN` viaja en `X-CSRF-Token` y el navegador agrega `Origin`. La sesión es una cookie HttpOnly: nada se guarda en el almacenamiento local.
import type { components } from "../../api/schema";
import { ApiError } from "../../api/http";

export type Problem = components["schemas"]["Problem"];

/** Error con el problema RFC 9457 del servidor; la interfaz decide el mensaje por `status` y `code`, nunca lo muestra crudo. */
export class ProblemError extends ApiError {
  readonly problem: Partial<Problem>;
  constructor(status: number, problem: Partial<Problem>) {
    super(status);
    this.problem = problem;
  }
}

/** Valor anti-CSRF ligado a la sesión; cambia cuando la sesión rota. */
export function csrfToken(): string {
  const par = document.cookie.split("; ").find((c) => c.startsWith("XSRF-TOKEN="));
  return par ? decodeURIComponent(par.slice("XSRF-TOKEN=".length)) : "";
}

/** Envía JSON y devuelve el cuerpo tipado; 204 devuelve `undefined`. */
export async function sendJson<T>(
  method: "POST" | "PUT" | "PATCH" | "DELETE",
  url: string,
  body?: unknown,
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
    const problema = (await respuesta.json().catch(() => ({}))) as Partial<Problem>;
    throw new ProblemError(respuesta.status, problema);
  }
  if (respuesta.status === 204) return undefined as T;
  return (await respuesta.json().catch(() => undefined)) as T;
}

/** Acción sensible sin segundo factor reciente (D-09): la interfaz pide el código y reintenta. */
export const needsTotp = (e: unknown) =>
  e instanceof ProblemError && e.status === 403 && e.problem.code === "totp_required";

export const problemCode = (e: unknown) => (e instanceof ProblemError ? e.problem.code : undefined);
export const problemStatus = (e: unknown) => (e instanceof ApiError ? e.status : 0);
