// Guarda por rol (SPEC-004 R7, R8; IUI-F0-03): estado vacío diseñado sin vista, vista registrada y ruta no permitida.
// Se monta con react-dom en jsdom; los textos esperados salen del catálogo (FE-96), no de literales.
import { act, type ReactNode } from "react";
import { createRoot, type Root } from "react-dom/client";
import { MemoryRouter } from "react-router";
import { afterEach, beforeEach, describe, expect, it } from "vitest";
import type { Me, Role } from "../api/types";
import { t } from "../i18n";
import { RouteGate } from "./RouteGate";
import { ROUTES, type AppRoute } from "./routes";
import { MeContext } from "./useSession";

declare global {
  var IS_REACT_ACT_ENVIRONMENT: boolean | undefined;
}

let contenedor: HTMLDivElement;
let raiz: Root;

beforeEach(() => {
  globalThis.IS_REACT_ACT_ENVIRONMENT = true;
  contenedor = document.createElement("div");
  document.body.append(contenedor);
  raiz = createRoot(contenedor);
  document.title = "";
});

afterEach(() => {
  act(() => raiz.unmount());
  contenedor.remove();
});

function montar(ruta: AppRoute, rol: Role, hijos?: ReactNode) {
  const me: Me = { user_id: "00000000-0000-4000-8000-000000000001", display_name: "Ana Quispe", role: rol };
  act(() =>
    raiz.render(
      <MemoryRouter>
        <MeContext value={me}>
          <RouteGate route={ruta}>{hijos}</RouteGate>
        </MeContext>
      </MemoryRouter>,
    ),
  );
}

const ruta = (path: string) => {
  const r = ROUTES.find((x) => x.path === path);
  if (!r) throw new Error(`ruta ausente: ${path}`);
  return r;
};

describe("RouteGate", () => {
  it("sin vista registrada muestra el estado vacío diseñado con su pista, la acción de volver y el título de la ruta", () => {
    const r = ruta("/ops/detection");
    montar(r, "admin");
    const titulo = contenedor.querySelector("h2");
    expect(titulo?.textContent).toBe(t("state.notReady"));
    expect(contenedor.textContent).toContain(t("state.notReadyHint"));
    const volver = contenedor.querySelector("a");
    expect(volver?.textContent).toBe(t("state.backToPanel"));
    expect(volver?.getAttribute("href")).toBe("/panel");
    expect(document.title).toBe(t("app.titleFormat", { page: t(r.label) }));
  });

  it("con vista registrada la muestra sin el estado vacío", () => {
    const r = ruta("/ops/detection");
    montar(r, "admin", <p>Contenido de la vista</p>);
    expect(contenedor.textContent).toContain("Contenido de la vista");
    expect(contenedor.textContent).not.toContain(t("state.notReady"));
    expect(document.title).toBe(t("app.titleFormat", { page: t(r.label) }));
  });

  it("una ruta no permitida al rol se trata como inexistente", () => {
    montar(ruta("/admin/users"), "user", <p>Contenido de la vista</p>);
    expect(contenedor.querySelector("h2")?.textContent).toBe(t("state.notFound"));
    expect(contenedor.textContent).toContain(t("state.notFoundHint"));
    expect(contenedor.textContent).not.toContain("Contenido de la vista");
    expect(document.title).toBe(t("app.titleFormat", { page: t("state.notFound") }));
  });
});
