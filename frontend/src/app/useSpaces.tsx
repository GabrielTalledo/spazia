// Espacios del actor y espacio activo en la URL (SPEC-008 R1, R2; INV-05): el parámetro `space` lleva el slug y no hay estado oculto.
import { useQuery } from "@tanstack/react-query";
import { createContext, useContext } from "react";
import { listSpaces, type SpaceSummary } from "../api/endpoints";
import { catalogClass, keys } from "../api/queries";
import { useMe } from "./useSession";

export const SPACE_PARAM = "space";
/** Valor de `space` que pide la vista conjunta de los espacios del actor (FE-98). */
export const ALL_SPACES = "all";

/** El servidor filtra por rol; además el operador solo ve los asignados en /me (INV-05). */
export function useSpaces() {
  const me = useMe();
  const consulta = useQuery({
    queryKey: keys.spaces,
    queryFn: ({ signal }) => listSpaces({ signal }),
    ...catalogClass,
  });
  const asignados = me.role === "operator" ? me.space_ids : undefined;
  const todos: SpaceSummary[] = (consulta.data ?? []).filter((e) => !asignados || asignados.includes(e.space_id));
  // `espacios` son los que se pueden elegir; `todos` suma los archivados para nombrar sus registros anteriores.
  const espacios = todos.filter((e) => e.status !== "archived");
  return { espacios, todos, status: consulta.status, refetch: consulta.refetch };
}

export const ActiveSpaceContext = createContext<SpaceSummary | null>(null);

/** Espacio resuelto por la guarda del panel; las vistas lo leen en vez de repetir la resolución. */
export function useActiveSpace(): SpaceSummary {
  const espacio = useContext(ActiveSpaceContext);
  if (!espacio) throw new Error("useActiveSpace se usa dentro de SpaceGate");
  return espacio;
}
