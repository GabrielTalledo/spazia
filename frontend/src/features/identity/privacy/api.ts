// Exportar y borrar mis datos (FE-94, ARCO) con los tipos generados de contracts/openapi (X-26).
import { getJson } from "../../../api/http";
import type { components } from "../../../api/schema";
import { sendJson } from "../http";

export type DataExport = components["schemas"]["DataExport"];

/** Sin parámetros devuelve la ruta autenticada del archivo y su vigencia; el archivo sale con `?download=true`. */
export const prepareExport = () => getJson<DataExport>("/api/v1/me/data-export");

/** Baja ARCO: el servidor borra, verifica y cierra la sesión; 409 `last_admin` si es la única administradora. */
export const eraseMyAccount = () => sendJson<void>("DELETE", "/api/v1/me");
