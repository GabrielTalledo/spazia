// Baja de correos sin sesión (FE-202): consultar el enlace no cambia nada; confirmar usa la baja en un clic (RFC 8058).
import type { components } from "../../api/schema";

export type EmailKind = components["schemas"]["EmailKind"];
export type LinkInfo = components["schemas"]["EmailUnsubscribeInfo"];
export type Failure = "invalid" | "expired" | "forbidden" | "busy" | "error";

export class LinkError extends Error {
  constructor(readonly failure: Failure) {
    super(failure);
  }
}

/** Traduce la respuesta a lo que la persona puede hacer; ningún código interno llega a la pantalla. */
export function failureOf(status: number, code?: string): Failure {
  if (status === 429) return "busy";
  if (status === 401 && code === "token_expired") return "expired";
  if (status === 403) return "forbidden";
  if (status === 400 || status === 401 || status === 404) return "invalid";
  return "error";
}

async function call(token: string, init?: RequestInit): Promise<Response> {
  const url = `/api/v1/email-unsubscribe?token=${encodeURIComponent(token)}`;
  const res = await fetch(url, { ...init, credentials: "omit" }).catch(() => {
    throw new LinkError("error");
  });
  if (res.ok) return res;
  const problem = (await res.json().catch(() => null)) as { code?: string } | null;
  throw new LinkError(failureOf(res.status, problem?.code));
}

export const readLink = async (token: string, signal?: AbortSignal) =>
  (await (await call(token, { signal })).json()) as LinkInfo;

export const confirmLink = async (token: string) => {
  await call(token, {
    method: "POST",
    headers: { "Content-Type": "application/x-www-form-urlencoded" },
    body: "List-Unsubscribe=One-Click",
  });
};
