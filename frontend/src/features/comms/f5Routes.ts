// Activa las rutas F5 de comunicaciones: boletines y aprobaciones de envío (FE-31, FE-34).
import type { F5Registration } from "../../app/f5Routes";

export const f5Routes: readonly F5Registration[] = [
  { path: "/ops/newsletters", built: true, view: () => import("./NewslettersView") },
  { path: "/admin/send-approvals", built: true, view: () => import("./ApprovalsView") },
];
