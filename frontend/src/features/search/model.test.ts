// Filtro por rol de la búsqueda global: fuentes consultables según la lista única de rutas y filtro sin tildes.
import { describe, expect, it } from "vitest";
import { composeRoutes, menuIn } from "../../app/routeList";
import { F5_DECLARED } from "../../app/f5Declared";
import { filterResults, onlyAllowed, sourcesFor, type SearchResult } from "./model";

const routes = composeRoutes(F5_DECLARED);
const result = (group: SearchResult["group"], title: string): SearchResult => ({
  id: `${group}-${title}`,
  group,
  title,
  detail: "",
  to: "/panel",
});
const all = [
  result("pages", "Estadísticas"),
  result("spaces", "Salón norte"),
  result("alerts", "Temperatura sobre el límite"),
  result("nodes", "Nodo del salón 1"),
  result("bookings", "Reserva en Salón norte"),
];

describe("búsqueda global", () => {
  it("una persona usuaria no consulta ni ve alertas o nodos", () => {
    const sources = sourcesFor("user", routes);
    expect(sources).toMatchObject({ spaces: true, bookings: true, alerts: false, nodes: false });
    expect(onlyAllowed(all, sources).map((r) => r.group)).toEqual(["pages", "spaces", "bookings"]);
    expect(menuIn("user", routes).some((r) => r.path.startsWith("/ops/alert") || r.path.startsWith("/admin"))).toBe(
      false,
    );
  });

  it("operador y administrador consultan alertas y nodos", () => {
    for (const role of ["operator", "admin"] as const) {
      expect(onlyAllowed(all, sourcesFor(role, routes))).toHaveLength(all.length);
    }
  });

  it("filtra sin distinguir tildes ni mayúsculas y por el nombre del grupo", () => {
    const names = (query: string) =>
      filterResults(all, query, (g) => (g === "nodes" ? "Nodos" : "")).map((r) => r.title);
    expect(names("SALON norte")).toEqual(["Salón norte", "Reserva en Salón norte"]);
    expect(names("nodos")).toEqual(["Nodo del salón 1"]);
    expect(names("")).toEqual(["Estadísticas", "Salón norte"]);
    expect(names("zzz")).toEqual([]);
  });
});
