// La sustitución de `react-style-singleton` aplica el bloqueo de desplazamiento por hoja construida, sin <style> en línea
// (SPEC-003 R35). jsdom no implementa hojas construidas: se sustituyen las dos piezas del CSSOM que usa.
import { act } from "react";
import { createRoot } from "react-dom/client";
import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import { styleSingleton, stylesheetSingleton } from "./styleSingleton";

declare global {
  var IS_REACT_ACT_ENVIRONMENT: boolean | undefined;
}

class Sheet {
  css = "";
  replaceSync(css: string) {
    this.css = css;
  }
}

const adopted = () => (document.adoptedStyleSheets as unknown as Sheet[]).map((s) => s.css);

beforeEach(() => {
  globalThis.IS_REACT_ACT_ENVIRONMENT = true;
  vi.stubGlobal("CSSStyleSheet", Sheet);
  Object.defineProperty(document, "adoptedStyleSheets", { configurable: true, writable: true, value: [] });
});

afterEach(() => {
  Reflect.deleteProperty(document, "adoptedStyleSheets");
  vi.unstubAllGlobals();
});

describe("hoja de estilos compartida", () => {
  it("entra con el primer uso, sale con el último y no crea ningún <style>", () => {
    const sheet = stylesheetSingleton();
    sheet.add("body{overflow:hidden}");
    sheet.add("body{overflow:hidden}");
    expect(adopted()).toEqual(["body{overflow:hidden}"]);
    sheet.remove();
    expect(adopted()).toHaveLength(1);
    sheet.remove();
    expect(adopted()).toEqual([]);
    expect(document.querySelector("style")).toBeNull();
  });

  it("el componente aplica los estilos mientras está montado y los renueva solo si son dinámicos", () => {
    const Style = styleSingleton();
    const root = createRoot(document.createElement("div"));
    act(() => root.render(<Style styles="a{}" />));
    act(() => root.render(<Style styles="b{}" />));
    expect(adopted()).toEqual(["a{}"]);
    act(() => root.render(<Style styles="b{}" dynamic />));
    expect(adopted()).toEqual(["b{}"]);
    act(() => root.unmount());
    expect(adopted()).toEqual([]);
  });
});
