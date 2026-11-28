// Pruebas de la lista única de rutas (SPEC-004 §2.9): menú por rol, rutas sin repetir y textos del catálogo.
import { describe, expect, it } from "vitest";
import { es } from "../i18n/es";
import { t } from "../i18n";
import { LINK_ALIASES, ROUTES, canSee, firstRoute, loginPath, menuFor, safeReturn } from "./routes";

describe("rutas", () => {
  it("no repite caminos y todo rótulo existe en el catálogo", () => {
    expect(new Set(ROUTES.map((r) => r.path)).size).toBe(ROUTES.length);
    for (const r of ROUTES) expect(es[r.label], r.path).toBeTruthy();
  });
  it("el menú solo ofrece lo construido y permitido", () => {
    for (const rol of ["user", "operator", "admin"] as const) {
      for (const r of menuFor(rol)) {
        expect(r.built).toBe(true);
        expect(canSee(r, rol)).toBe(true);
      }
    }
    expect(firstRoute("user")).toBe("/panel");
  });
  it("las secciones de administración no son visibles para usuario ni operador", () => {
    const admin = ROUTES.filter((r) => r.path.startsWith("/admin/users"));
    for (const r of admin) {
      expect(canSee(r, "user")).toBe(false);
      expect(canSee(r, "operator")).toBe(false);
      expect(canSee(r, "admin")).toBe(true);
    }
  });
});

describe("t()", () => {
  it("devuelve el texto y sustituye parámetros", () => {
    expect(t("state.notAllowed")).toBe("Esta sección no está disponible para tu rol");
    expect(es["app.name"]).toBe(t("app.name"));
  });
  it("el enlace del correo de avisos apunta a una ruta construida y el ingreso conserva el regreso", () => {
    const destino = LINK_ALIASES["/notificaciones"];
    expect(ROUTES.find((r) => r.path === destino)?.built).toBe(true);
    expect(loginPath("/notificaciones")).toBe("/login?return_to=%2Fnotificaciones");
    expect(loginPath("/panel")).toBe("/login");
    expect(loginPath("//evil.test")).toBe("/login");
  });
  it("una sesión terminada conserva la ruta y avisa en el ingreso", () => {
    expect(loginPath("/admin/audit", true)).toBe("/login?return_to=%2Fadmin%2Faudit&ended=1");
    expect(loginPath("/", true)).toBe("/login?ended=1");
    expect(loginPath("//evil.test", true)).toBe("/login?ended=1");
  });
  it("conserva la consulta de los enlaces de correo", () => {
    expect(loginPath("/ops/comms?tab=daily")).toBe("/login?return_to=%2Fops%2Fcomms%3Ftab%3Ddaily");
    expect(loginPath("/bookings")).toBe("/login?return_to=%2Fbookings");
    expect(loginPath("/admin/ai")).toBe("/login?return_to=%2Fadmin%2Fai");
  });
  it("solo admite destinos internos conocidos", () => {
    const ajenos = [
      "//evil.test",
      "/\\evil.test",
      "https://evil.test",
      "/no-existe",
      "/login",
      "/bookings#x",
      "/bookings?a=//\\",
    ];
    for (const destino of ajenos) expect(safeReturn(destino)).toBeNull();
    expect(safeReturn("/ops/devices/n-1")).toBe("/ops/devices/n-1");
  });
});
