// Rutas de F5 (LOTE-F5-01): declaradas ocultas, insertadas en la lista única y activables por registro desde cada carpeta.
import { describe, expect, it } from "vitest";
import { es } from "../i18n/es";
import { F5_DECLARED, F5_REGISTRATIONS, F5_ROUTES, F5_VIEWS, applyRegistrations } from "./f5Routes";
import { ROUTES, menuFor } from "./routes";

describe("rutas de F5", () => {
  it("todas están en la lista única con fase F5 y rótulo del catálogo", () => {
    for (const { route } of F5_ROUTES) {
      expect(
        ROUTES.some((r) => r.path === route.path),
        route.path,
      ).toBe(true);
      expect(route.phase).toBe("F5");
      expect(es[route.label], route.path).toBeTruthy();
    }
  });

  it("cada ruta se inserta tras una ruta que existe", () => {
    for (const { route, after } of F5_ROUTES) {
      const i = ROUTES.findIndex((r) => r.path === route.path);
      expect(i, route.path).toBeGreaterThan(0);
      expect(
        ROUTES.some((r) => r.path === after),
        after,
      ).toBe(true);
    }
  });

  it("sin registros de los lotes, ninguna aparece en el menú de ningún rol", () => {
    const sinRegistro = F5_DECLARED.filter(({ route }) => !F5_REGISTRATIONS.some((r) => r.path === route.path));
    for (const rol of ["user", "operator", "admin"] as const) {
      const menu = menuFor(rol).map((r) => r.path);
      for (const { route } of sinRegistro) expect(menu).not.toContain(route.path);
    }
  });

  it("todo registro de un lote apunta a una ruta declarada", () => {
    const declaradas = new Set(F5_DECLARED.map(({ route }) => route.path));
    for (const r of F5_REGISTRATIONS) expect(declaradas.has(r.path), r.path).toBe(true);
    expect(Object.keys(F5_VIEWS).every((p) => declaradas.has(p))).toBe(true);
  });

  it("un registro activa su ruta y aporta su vista sin mover las demás", () => {
    const vista = () => Promise.resolve({ default: () => null });
    const { routes, views } = applyRegistrations(F5_DECLARED, [
      { path: "/ops/board", built: true, view: vista },
      { path: "/no-declarada", built: true },
    ]);
    expect(routes.map((e) => e.route.path)).toEqual(F5_DECLARED.map((e) => e.route.path));
    expect(routes.find((e) => e.route.path === "/ops/board")?.route.built).toBe(true);
    expect(routes.filter((e) => e.route.built)).toHaveLength(1);
    expect(views).toEqual({ "/ops/board": vista });
  });
});
