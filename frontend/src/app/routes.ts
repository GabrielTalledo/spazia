// Lista única de rutas (SD-01, SPEC-004 §2.9): alimenta la barra lateral, el enrutador y la guarda por rol.
// El servidor decide siempre la autorización real (PV-07); aquí solo se decide qué se muestra.
import type { Role } from "../api/types";
import type { MessageKey } from "../i18n";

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
  | "privacy";

export interface AppRoute {
  path: string;
  label: MessageKey;
  group: Group;
  icon: IconName;
  access: Record<Role, Access>;
  /** Primera fase que la construye (destinos.csv); solo informativa, nunca se muestra. */
  phase: "F1" | "F2" | "F3" | "F4";
  built: boolean;
}

const todos: Record<Role, Access> = { user: "full", operator: "full", admin: "full" };
const operacion: Record<Role, Access> = { user: "none", operator: "full", admin: "full" };
const solo: Record<Role, Access> = { user: "none", operator: "none", admin: "full" };
const usuarioReducido: Record<Role, Access> = { user: "limited", operator: "full", admin: "full" };
const operadorReducido: Record<Role, Access> = { user: "none", operator: "limited", admin: "full" };

export const ROUTES: AppRoute[] = [
  { path: "/", label: "route.home", group: "main", icon: "home", access: todos, phase: "F4", built: false },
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
    path: "/assistant",
    label: "route.assistant",
    group: "main",
    icon: "assistant",
    access: usuarioReducido,
    phase: "F4",
    built: false,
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
    path: "/ops/comms",
    label: "route.comms",
    group: "operations",
    icon: "comms",
    access: operacion,
    phase: "F4",
    built: false,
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
    path: "/ops/detection",
    label: "route.detection",
    group: "operations",
    icon: "detection",
    access: operacion,
    phase: "F4",
    built: false,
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
    path: "/admin/models",
    label: "route.models",
    group: "admin",
    icon: "models",
    access: solo,
    phase: "F4",
    built: false,
  },
  { path: "/admin/ai", label: "route.ai", group: "admin", icon: "ai", access: solo, phase: "F4", built: false },
  { path: "/admin/api", label: "route.api", group: "admin", icon: "api", access: solo, phase: "F4", built: false },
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

/** Ruta inicial: la primera entrada visible; evita dejar al usuario en un estado vacío al abrir «/». */
export const firstRoute = (role: Role) => menuFor(role)[0]?.path ?? "/panel";

/**
 * Enlaces que la plataforma pone en sus correos (RF-13, FE-108): el correo apunta a «/notificaciones», que aquí se resuelve a la
 * bandeja de avisos. Quien no tiene sesión pasa antes por el ingreso y vuelve a esta misma dirección.
 */
export const LINK_ALIASES: Readonly<Record<string, string>> = { "/notificaciones": "/notices" };

/** Dirección de ingreso: solo los enlaces de correo conservan a dónde volver; el resto vuelve al inicio como siempre. */
export function loginPath(pathname: string, ended = false): string {
  const params = new URLSearchParams();
  const vuelve = pathname in LINK_ALIASES || (ended && /^\/[A-Za-z0-9/_-]*$/.test(pathname) && pathname !== "/");
  if (vuelve) params.set("return_to", pathname);
  if (ended) params.set("ended", "1");
  const consulta = params.toString();
  return consulta ? `/login?${consulta}` : "/login";
}
