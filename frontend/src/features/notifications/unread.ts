// Lectura de la bandeja que necesita la cabecera (FE-36); aparte de model.ts para que el resto de la lógica
// no entre en el paquete inicial.
import type { Notification } from "./api";

export const unreadCount = (items: readonly Notification[]) => items.filter((n) => !n.read_at).length;

/** Marca como leídas en memoria (respuesta inmediata); `ids` vacío marca todas las creadas hasta `before`. */
export function withRead(items: readonly Notification[], at: string, ids?: ReadonlySet<string>): Notification[] {
  return items.map((n) =>
    n.read_at || (ids ? !ids.has(n.notification_id) : Date.parse(n.created_at) > Date.parse(at))
      ? n
      : { ...n, read_at: at },
  );
}
