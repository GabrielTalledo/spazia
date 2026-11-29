// Lista única de rutas (SD-01, SPEC-004 §2.9): alimenta la barra lateral, el enrutador y la guarda por rol.
// El servidor decide siempre la autorización real (PV-07); aquí solo se decide qué se muestra.
import type { Role } from "../api/types";
import type { MessageKey } from "../i18n";
import { ACCESS } from "./access";
import { F4_ROUTES } from "./f4Routes";
import { F5_ROUTES } from "./f5Routes";

export type Group = "main" | "operations" | "admin" | "account";
/** full: alcance completo; limited: alcance reducido (DLT-017); none: oculta. */
export type Access = "full" | "limited" | "none";
export type IconName =
  | "home"
  | "panel"
  | "map"
  | "bookings"
  | "assistant"
  | "notices"
  | "alerts"
  | "stats"
  | "comms"
  | "tasks"
  | "reports"
  | "devices"
  | "detection"
  | "logs"
  | "users"
  | "spaces"
  | "nodes"
  | "models"
  | "ai"
  | "api"
  | "audit"
  | "costs"
  | "backup"
  | "profile"
  | "privacy"
  | "events"
  | "incidents"
  | "analysis"
  | "newsletters"
  | "surveys"
  | "board"
  | "assets"
  | "approvals"
  | "templates"
  | "fleet"
  | "openData";

export interface AppRoute {
  path: string;
  label: MessageKey;
  group: Group;
  icon: IconName;
  access: Record<Role, Access>;
  /** Primera fase que la construye (destinos.csv); solo informativa, nunca se muestra. */
  phase: "F1" | "F2" | "F3" | "F4" | "F5";
  built: boolean;
}

const { todos, operacion, solo, usuarioReducido, operadorReducido } = ACCESS;

const BASE: AppRoute[] = [
  { path: "/panel", label: "route.panel", group: "main", icon: "panel", access: todos, phase: "F1", built: true },
  { path: "/map", label: "route.map", group: "main", icon: "map", access: todos, phase: "F2", built: true },
  {
    path: "/bookings",
    label: "route.bookings",
    group: "main",
    icon: "bookings",
    access: todos,
    phase: "F2",
    built: true,
  },
  {
    path: "/notices",
    label: "route.notices",
    group: "main",
    icon: "notices",
    access: usuarioReducido,
    phase: "F3",
    built: true,
  },
  {
    path: "/ops/alerts",
    label: "route.alerts",
    group: "operations",
    icon: "alerts",
    access: operacion,
    phase: "F2",
    built: true,
  },
  {
    path: "/ops/stats",
    label: "route.stats",
    group: "operations",
    icon: "stats",
    access: usuarioReducido,
    phase: "F3",
    built: true,
  },
  {
    path: "/ops/tasks",
    label: "route.tasks",
    group: "operations",
    icon: "tasks",
    access: operadorReducido,
    phase: "F3",
    built: true,
  },
  {
    path: "/ops/reports",
    label: "route.reports",
    group: "operations",
    icon: "reports",
    access: operacion,
    phase: "F3",
    built: true,
  },
  {
    path: "/ops/devices",
    label: "route.devices",
    group: "operations",
    icon: "devices",
    access: operacion,
    phase: "F1",
    built: true,
  },
  {
    path: "/ops/logs",
    label: "route.logs",
    group: "operations",
    icon: "logs",
    access: operadorReducido,
    phase: "F3",
    built: true,
  },
  {
    path: "/admin/users",
    label: "route.users",
    group: "admin",
    icon: "users",
    access: solo,
    phase: "F2",
    built: true,
  },
  {
    path: "/admin/spaces",
    label: "route.spaces",
    group: "admin",
    icon: "spaces",
    access: solo,
    phase: "F1",
    built: true,
  },
  {
    path: "/admin/nodes",
    label: "route.nodes",
    group: "admin",
    icon: "nodes",
    access: solo,
    phase: "F3",
    built: true,
  },
  {
    path: "/admin/audit",
    label: "route.audit",
    group: "admin",
    icon: "audit",
    access: solo,
    phase: "F3",
    built: true,
  },
  {
    path: "/admin/costs",
    label: "route.costs",
    group: "admin",
    icon: "costs",
    access: solo,
    phase: "F3",
    built: true,
  },
  {
    path: "/admin/backup",
    label: "route.backup",
    group: "admin",
    icon: "backup",
    access: solo,
    phase: "F3",
    built: true,
  },
  {
    path: "/profile",
    label: "route.profile",
    group: "account",
    icon: "profile",
    access: todos,
    phase: "F2",
    built: true,
  },
  {
    path: "/privacy",
    label: "route.privacy",
    group: "account",
    icon: "privacy",
    access: todos,
    phase: "F3",
    built: true,
  },
];

/**
 * Lista única: las rutas de F4 viven en `features/<f>/routes.ts` y las de F5 en `f5Routes.ts` (cada lote las activa desde su
 * carpeta); se insertan tras la ruta `after`, en el orden en que se declaran; `after` vacío las pone al inicio. El orden de
 * las demás no cambia.
 */
function compose(base: AppRoute[], ...extras: readonly (readonly { route: AppRoute; after: string }[])[]): AppRoute[] {
  const out = [...base];
  for (const { route, after } of extras.flat()) {
    const i = out.findIndex((r) => r.path === after);
    out.splice(i + 1, 0, route);
  }
  return out;
}

export const ROUTES: AppRoute[] = compose(BASE, F4_ROUTES, F5_ROUTES);

export const GROUP_LABEL: Record<Group, MessageKey> = {
  main: "group.main",
  operations: "group.operations",
  admin: "group.admin",
  account: "group.account",
};

export const canSee = (route: AppRoute, role: Role) => route.access[role] !== "none";

/** Entradas del menú: solo lo construido y permitido al rol (R7, R8); `built` se puede forzar en las pruebas. */
export function menuFor(role: Role, routes: AppRoute[] = ROUTES): AppRoute[] {
  return routes.filter((ruta) => ruta.built && canSee(ruta, role));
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
