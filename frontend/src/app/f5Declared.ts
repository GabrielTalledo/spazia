// Declaración de las rutas de F5 (LOTE-F5-01): nacen ocultas (`built: false`) y cada lote las activa desde su carpeta.
// Sin `import.meta.glob`: este módulo también se carga en Node (pruebas e2e).
import type { MessageKey } from "../i18n";
import { ACCESS } from "./access";
import type { FeatureViews, ViewLoader } from "./featureViews";
import type { AppRoute } from "./routeList";

/** Registro de un lote: activa una ruta declarada abajo, ajusta lo que necesite y aporta su vista diferida. */
export interface F5Registration extends Partial<Omit<AppRoute, "path" | "phase" | "label">> {
  path: string;
  label?: MessageKey;
  view?: ViewLoader;
}

export type F5Entry = { route: AppRoute; after: string };

const { todos, operacion, solo, usuarioReducido } = ACCESS;

const oculta = (route: Omit<AppRoute, "phase" | "built">, after: string): F5Entry => ({
  route: { ...route, phase: "F5", built: false },
  after,
});

/** Declaración de F5 en el orden del menú; los registros de los lotes nunca cambian `path` ni el punto de inserción. */
export const F5_DECLARED: readonly F5Entry[] = [
  oculta({ path: "/events", label: "route.events", group: "main", icon: "events", access: todos }, "/bookings"),
  oculta(
    {
      path: "/ops/incidents",
      label: "route.incidents",
      group: "operations",
      icon: "incidents",
      access: usuarioReducido,
    },
    "/ops/alerts",
  ),
  oculta(
    { path: "/ops/analysis", label: "route.analysis", group: "operations", icon: "analysis", access: operacion },
    "/ops/stats",
  ),
  oculta(
    {
      path: "/ops/newsletters",
      label: "route.newsletters",
      group: "operations",
      icon: "newsletters",
      access: operacion,
    },
    "/ops/comms",
  ),
  oculta(
    { path: "/ops/surveys", label: "route.surveys", group: "operations", icon: "surveys", access: operacion },
    "/ops/newsletters",
  ),
  oculta(
    { path: "/ops/board", label: "route.board", group: "operations", icon: "board", access: operacion },
    "/ops/tasks",
  ),
  oculta(
    { path: "/ops/assets", label: "route.assets", group: "operations", icon: "assets", access: operacion },
    "/ops/board",
  ),
  oculta(
    { path: "/admin/send-approvals", label: "route.sendApprovals", group: "admin", icon: "approvals", access: solo },
    "/admin/users",
  ),
  oculta(
    { path: "/admin/space-templates", label: "route.spaceTemplates", group: "admin", icon: "templates", access: solo },
    "/admin/spaces",
  ),
  oculta({ path: "/admin/fleet", label: "route.fleet", group: "admin", icon: "fleet", access: solo }, "/admin/nodes"),
  oculta(
    { path: "/admin/open-data", label: "route.openData", group: "admin", icon: "openData", access: solo },
    "/admin/api",
  ),
];

/** Aplica los registros sobre lo declarado; un registro de una ruta no declarada se ignora (lo vigila su prueba). */
export function applyRegistrations(
  declared: readonly F5Entry[],
  registrations: readonly F5Registration[],
): { routes: F5Entry[]; views: FeatureViews } {
  const views: Record<string, ViewLoader> = {};
  const routes = declared.map(({ route, after }) => {
    const propios = registrations.filter((r) => r.path === route.path);
    let merged = route;
    for (const { view, path, ...cambios } of propios) {
      merged = { ...merged, ...cambios, path, phase: "F5" };
      if (view) views[path] = view;
    }
    return { route: merged, after };
  });
  return { routes, views };
}
