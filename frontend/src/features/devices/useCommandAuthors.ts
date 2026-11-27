// Autoría de las órdenes para la auditoría IoT (FE-61, DLT-019): cruza el registro de auditoría con los nombres de las
// personas; una orden sin persona la emitió la plataforma (regla de alerta o tarea, FE-100). Solo lectura, solo administrador.
import { useQuery } from "@tanstack/react-query";
import { STALE } from "../../api/queries";
import { listCommandAudit, listUserNames } from "./api";

export type Author = { kind: "person"; name: string } | { kind: "platform" } | { kind: "unknown" };

/** Resuelve la autoría a partir de los datos ya leídos; separado para probarlo sin red. */
export function resolveAuthor(
  commandId: string,
  actors: Map<string, string | null>,
  names: Map<string, string>,
): Author {
  if (!actors.has(commandId)) return { kind: "unknown" };
  const actor = actors.get(commandId);
  if (!actor) return { kind: "platform" };
  const name = names.get(actor);
  return name ? { kind: "person", name } : { kind: "unknown" };
}

export function useCommandAuthors(enabled: boolean) {
  const audit = useQuery({
    queryKey: ["devices", "command-audit"],
    queryFn: ({ signal }) => listCommandAudit({ signal }),
    enabled,
    staleTime: 0,
    refetchInterval: enabled ? 30_000 : false,
  });
  const users = useQuery({
    queryKey: ["devices", "user-names"],
    queryFn: ({ signal }) => listUserNames({ signal }),
    enabled,
    staleTime: STALE.catalog,
  });
  const actors = new Map<string, string | null>();
  for (const e of audit.data?.items ?? []) if (e.target_id) actors.set(e.target_id, e.actor_id);
  const names = new Map<string, string>();
  for (const u of users.data?.items ?? []) if (u.user_id) names.set(u.user_id, u.display_name);
  return (commandId: string) => resolveAuthor(commandId, actors, names);
}
