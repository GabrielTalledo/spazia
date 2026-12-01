// Lógica pura de la búsqueda global: qué fuentes puede consultar cada rol (según la lista única de rutas, SD-01) y filtro
// de resultados sin distinguir tildes ni mayúsculas. El servidor decide siempre la autorización real (PV-07).
import { menuIn, type AppRoute } from "../../app/routeList";
import type { Role } from "../../api/types";

/** Vista a la que lleva cada fuente: si el rol no la ve, la fuente ni se consulta ni se muestra. */
const SOURCE_ROUTE = {
  spaces: "/panel",
  alerts: "/ops/alerts",
  nodes: "/ops/devices",
  bookings: "/bookings",
  assistant: "/assistant",
} as const;

export type Source = keyof typeof SOURCE_ROUTE;
export type ResultGroup = "pages" | Source;
export const GROUP_ORDER: readonly ResultGroup[] = ["pages", "spaces", "alerts", "nodes", "bookings", "assistant"];
export const PER_GROUP = 6;

export interface SearchResult {
  id: string;
  group: ResultGroup;
  /** Descripción en palabras; nunca un identificador. */
  title: string;
  detail: string;
  to: string;
  state?: { draft: string };
}

export function sourcesFor(role: Role, routes: readonly AppRoute[]): Record<Source, boolean> {
  const visibles = new Set(menuIn(role, routes).map((r) => r.path));
  return Object.fromEntries(
    Object.entries(SOURCE_ROUTE).map(([fuente, ruta]) => [fuente, visibles.has(ruta)]),
  ) as Record<Source, boolean>;
}

/** Segunda barrera: un resultado de una fuente no permitida no se muestra aunque quede en memoria. */
export const onlyAllowed = (results: readonly SearchResult[], sources: Record<Source, boolean>) =>
  results.filter((r) => r.group === "pages" || sources[r.group]);

export const normalize = (texto: string) =>
  texto
    .normalize("NFD")
    .replace(/\p{Diacritic}/gu, "")
    .toLowerCase()
    .trim();

/**
 * Todas las palabras escritas deben aparecer en el título, la descripción o el nombre del grupo. Sin texto se ofrecen las
 * secciones y los espacios; con texto, hasta `PER_GROUP` por grupo, en el orden de `GROUP_ORDER`.
 */
export function filterResults(
  results: readonly SearchResult[],
  query: string,
  groupName: (group: ResultGroup) => string,
): SearchResult[] {
  const palabras = normalize(query).split(/\s+/).filter(Boolean);
  return GROUP_ORDER.flatMap((grupo) => {
    const delGrupo = results.filter((r) => r.group === grupo);
    if (!palabras.length) {
      if (grupo === "pages") return delGrupo;
      return grupo === "spaces" ? delGrupo.slice(0, PER_GROUP) : [];
    }
    return delGrupo
      .filter((r) => {
        const texto = normalize(`${r.title} ${r.detail} ${groupName(grupo)}`);
        return palabras.every((p) => texto.includes(p));
      })
      .slice(0, PER_GROUP);
  });
}
