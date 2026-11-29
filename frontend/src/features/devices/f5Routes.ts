// Activa «Flota» (/admin/fleet) en las rutas de F5 sin tocar la declaración común (F5-PLAN §3); vista diferida.
import type { F5Registration } from "../../app/f5Routes";

export const f5Routes: readonly F5Registration[] = [
  { path: "/admin/fleet", built: true, view: () => import("./FleetBoard") },
];
