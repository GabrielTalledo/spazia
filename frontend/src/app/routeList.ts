// Parte pura de la lista única de rutas: sin `import.meta.glob`, para componerla también desde Node (pruebas e2e). Los
// registros de F5 entran como argumento; la aplicación usa `routes.ts` (SD-01, SPEC-004 §2.9).
import type { Role } from "../api/types";
import type { MessageKey } from "../i18n";
import { ACCESS } from "./access";
import { F4_ROUTES } from "./f4Routes";
import type { F5Entry } from "./f5Declared";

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
  | "alarmPerformance"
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
    path: "/ops/alarm-performance",
    label: "route.alarmPerformance",
    group: "operations",
    icon: "alarmPerformance",
    access: operacion,
    phase: "F3",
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
 * Las rutas de F4 viven en `features/<f>/routes.ts` y las de F5 en `f5Declared.ts` (cada lote las activa desde su carpeta);
 * se insertan tras la ruta `after`, en el orden en que se declaran; `after` vacío las pone al inicio. El orden de las demás
 * no cambia.
 */
function compose(base: AppRoute[], ...extras: readonly (readonly { route: AppRoute; after: string }[])[]): AppRoute[] {
  const out = [...base];
  for (const { route, after } of extras.flat()) {
    const i = out.findIndex((r) => r.path === after);
    out.splice(i + 1, 0, route);
  }
  return out;
}

/** Lista completa a partir de las rutas de F5 ya compuestas con sus registros. */
export const composeRoutes = (f5: readonly F5Entry[]): AppRoute[] => compose(BASE, F4_ROUTES, f5);

export const canSee = (route: AppRoute, role: Role) => route.access[role] !== "none";

/** Entradas del menú: solo lo construido y permitido al rol (R7, R8). */
export function menuIn(role: Role, routes: readonly AppRoute[]): AppRoute[] {
  return routes.filter((ruta) => ruta.built && canSee(ruta, role));
}
