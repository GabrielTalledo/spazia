// Lista única de rutas (SD-01, SPEC-004 §2.9): alimenta la barra lateral, el enrutador y la guarda por rol.
// El servidor decide siempre la autorización real (PV-07); aquí solo se decide qué se muestra.
import type { Role } from "../api/types";
import type { MessageKey } from "../i18n";
import { F5_ROUTES } from "./f5Routes";
import { composeRoutes, menuIn, type AppRoute, type Group } from "./routeList";

export { canSee } from "./routeList";
export type { Access, AppRoute, Group, IconName } from "./routeList";

export const ROUTES: AppRoute[] = composeRoutes(F5_ROUTES);

export const GROUP_LABEL: Record<Group, MessageKey> = {
  main: "group.main",
  operations: "group.operations",
  admin: "group.admin",
  account: "group.account",
};

/** Entradas del menú sobre la lista única; las pruebas pueden pasar otra lista. */
export function menuFor(role: Role, routes: AppRoute[] = ROUTES): AppRoute[] {
  return menuIn(role, routes);
}

/**
 * Destino de la redirección de «/» cuando el inicio no tiene vista: la primera entrada visible distinta de «/»
 * (devolver «/» haría un bucle de redirecciones); evita dejar al usuario en un estado vacío.
 */
export const firstRoute = (role: Role) => menuFor(role).find((r) => r.path !== "/")?.path ?? "/panel";

/**
 * Enlaces que la plataforma pone en sus correos (RF-13, FE-108): el correo apunta a «/notificaciones», que aquí se resuelve a la
 * bandeja de avisos. Quien no tiene sesión pasa antes por el ingreso y vuelve a esta misma dirección.
 */
export const LINK_ALIASES: Readonly<Record<string, string>> = { "/notificaciones": "/notices" };

/** Una sola barra inicial (sin dominio ni esquema) y, opcional, una consulta de caracteres corrientes. */
const DESTINO = /^(\/(?!\/)[A-Za-z0-9/_-]*)(\?[A-Za-z0-9=&%+_.,:-]*)?$/;

/** Destino de regreso válido: solo direcciones que la interfaz conoce; cualquier otra cosa se descarta (nulo). */
export function safeReturn(destino: string): string | null {
  const camino = DESTINO.exec(destino)?.[1];
  if (!camino) return null;
  const conocido =
    camino in LINK_ALIASES || camino.startsWith("/ops/devices/") || ROUTES.some((r) => r.path === camino);
  return conocido ? destino : null;
}

/**
 * Dirección de ingreso: conserva a dónde volver (enlaces de los correos y cualquier vista concreta). «/» y «/panel» a secas son
 * el punto de partida y solo se recuerdan si la sesión terminó estando en el panel.
 */
export function loginPath(destino: string, ended = false): string {
  const params = new URLSearchParams();
  const vuelve = safeReturn(destino) !== null && destino !== "/" && (ended || destino !== "/panel");
  if (vuelve) params.set("return_to", destino);
  if (ended) params.set("ended", "1");
  const consulta = params.toString();
  return consulta ? `/login?${consulta}` : "/login";
}
