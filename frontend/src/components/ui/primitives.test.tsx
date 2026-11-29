// Primitivas importadas del MVP (LOTE-F5-01): textos del catálogo (FE-96), rótulo referencial (FE-77), «Sin dato» sin
// variación (INV-03) y diálogo con nombre accesible y botón de cerrar. Se montan con react-dom en jsdom.
import { act } from "react";
import { createRoot, type Root } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it } from "vitest";
import { t } from "../../i18n";
import { Dialog, DialogContent, DialogDescription, DialogTitle } from "./Dialog";
import { KpiCard } from "./KpiCard";
import { PageHeader } from "./PageHeader";
import { StatusPill } from "./StatusPill";

declare global {
  var IS_REACT_ACT_ENVIRONMENT: boolean | undefined;
}

let host: HTMLDivElement;
let root: Root;

beforeEach(() => {
  globalThis.IS_REACT_ACT_ENVIRONMENT = true;
  host = document.createElement("div");
  document.body.append(host);
  root = createRoot(host);
});

afterEach(() => {
  act(() => root.unmount());
  host.remove();
  document.body.innerHTML = "";
});

describe("primitivas de la interfaz", () => {
  it("el encabezado rotula lo referencial con el texto del catálogo y un solo h1", () => {
    act(() => root.render(<PageHeader title="Análisis" referential />));
    expect(host.querySelectorAll("h1")).toHaveLength(1);
    expect(host.textContent).toContain(t("ui.referential"));
    expect(t("ui.referential")).toBe("Referencial, no confiable");
  });

  it("la tarjeta sin valor dice «Sin dato» y no muestra variación", () => {
    act(() => root.render(<KpiCard title="Ocupación" value={null} delta={{ value: 3, hint: "frente a ayer" }} />));
    expect(host.textContent).toContain(t("ui.noData"));
    expect(host.textContent).not.toContain("frente a ayer");
  });

  it("la etiqueta de estado lleva texto además del color", () => {
    act(() => root.render(<StatusPill tone="warn">Atención</StatusPill>));
    expect(host.textContent).toBe("Atención");
    expect(host.querySelector("svg")?.getAttribute("aria-hidden")).toBe("true");
  });

  it("el diálogo abierto tiene nombre accesible y botón de cerrar del catálogo", () => {
    act(() =>
      root.render(
        <Dialog open>
          <DialogContent>
            <DialogTitle>Nuevo boletín</DialogTitle>
            <DialogDescription>Programa el envío.</DialogDescription>
          </DialogContent>
        </Dialog>,
      ),
    );
    const dialogo = document.querySelector('[role="dialog"]');
    expect(dialogo).not.toBeNull();
    const titulo = document.getElementById(dialogo?.getAttribute("aria-labelledby") ?? "");
    expect(titulo?.textContent).toBe("Nuevo boletín");
    expect(dialogo?.textContent).toContain(t("ui.close"));
  });
});
