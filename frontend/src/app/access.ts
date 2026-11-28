// Perfiles de acceso por rol compartidos por la lista única y por los registros de rutas de cada funcionalidad (SD-01).
import type { Role } from "../api/types";
import type { Access } from "./routes";

export const ACCESS: Record<
  "todos" | "operacion" | "solo" | "usuarioReducido" | "operadorReducido",
  Record<Role, Access>
> = {
  todos: { user: "full", operator: "full", admin: "full" },
  operacion: { user: "none", operator: "full", admin: "full" },
  solo: { user: "none", operator: "none", admin: "full" },
  usuarioReducido: { user: "limited", operator: "full", admin: "full" },
  operadorReducido: { user: "none", operator: "limited", admin: "full" },
};
