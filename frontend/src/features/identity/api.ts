// Operaciones de la sesión y del segundo factor (D-09, FE-107) con los tipos generados de contracts/openapi (X-26).
import type { components, operations } from "../../api/schema";
import { sendJson } from "./http";

export type SessionState = components["schemas"]["SessionState"];
type Enrollment = operations["startTotpEnrollment"]["responses"][201]["content"]["application/json"];

/** Inicio del flujo OIDC del núcleo (302 a Google); `return_to` es una ruta relativa de la interfaz, sin consulta (contrato). */
export function loginUrl(returnTo = "/"): string {
  const camino = returnTo.split("?")[0]!;
  const limpio = /^\/(?!\/)[A-Za-z0-9/_-]*$/.test(camino) ? camino : "/";
  return limpio === "/" ? "/auth/login" : `/auth/login?return_to=${encodeURIComponent(limpio)}`;
}

/** Cierra la sesión de este dispositivo: el servidor borra la sesión y expira sus cookies. */
export const logout = () => sendJson<void>("DELETE", "/api/v1/auth/sessions/current");

/** Primer paso del alta del factor; 409 si ya está configurado. */
export const startTotpEnrollment = () => sendJson<Enrollment>("POST", "/api/v1/auth/totp-enrollment");

/** Valida el código (o uno de recuperación) y eleva la sesión; tras el alta trae los códigos de recuperación. */
export const verifyTotp = (code: string) => sendJson<SessionState>("POST", "/api/v1/auth/sessions/totp", { code });

/** Clave legible del URI otpauth para escribirla a mano en la aplicación de autenticación. */
export function secretOf(otpauthUri: string): string {
  try {
    const clave = new URL(otpauthUri).searchParams.get("secret") ?? "";
    return clave.replace(/(.{4})/g, "$1 ").trim();
  } catch {
    return "";
  }
}
