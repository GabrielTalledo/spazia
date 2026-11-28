// Exportar, rectificar y borrar mis datos (FE-94, ARCO) y consultar los plazos de conservación, con los tipos generados de contracts/openapi (X-26).
import { getJson } from "../../../api/http";
import type { components } from "../../../api/schema";
import { sendJson } from "../http";

export type DataExport = components["schemas"]["DataExport"];
export type RetentionEntry = components["schemas"]["RetentionEntry"];
type Me = components["schemas"]["Me"];

/** Sin parámetros devuelve la ruta autenticada del archivo y su vigencia; el archivo sale con `?download=true`. */
export const prepareExport = () => getJson<DataExport>("/api/v1/me/data-export");

/** Baja ARCO: el servidor borra, verifica y cierra la sesión; 409 `last_admin` si es la única administradora. */
export const eraseMyAccount = () => sendJson<void>("DELETE", "/api/v1/me");

/** Rectificación ARCO: corrige el nombre visible; 400 si no son 1 a 80 caracteres de una línea. */
export const rectifyMe = (displayName: string) => sendJson<Me>("PATCH", "/api/v1/me", { display_name: displayName });

/** Plazos de conservación por tipo de dato; solo lectura y común a todos los roles. */
export async function getRetention(): Promise<RetentionEntry[]> {
  return (await getJson<components["schemas"]["RetentionPolicy"]>("/api/v1/privacy/retention")).items;
}

type NameIssue = "privacy.name.empty" | "privacy.name.tooLong" | "privacy.name.invalid";

/** Control del nombre (1 a 80 caracteres, sin saltos de línea); devuelve la clave del error o `null`. */
export function nameIssue(valor: string): NameIssue | null {
  const limpio = valor.trim();
  if (!limpio) return "privacy.name.empty";
  if (/\p{Cc}/u.test(limpio)) return "privacy.name.invalid";
  return [...limpio].length > 80 ? "privacy.name.tooLong" : null;
}
