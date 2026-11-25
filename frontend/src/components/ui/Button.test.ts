// Regresión del botón de icono (WCAG 2.5.8): sin relleno horizontal que lo deje sin ancho útil.
import { describe, expect, it } from "vitest";
import { variantes } from "./Button";

describe("variantes del botón", () => {
  it("el tamaño icono no combina relleno horizontal con ancho fijo", () => {
    const clases = variantes({ size: "icon" }).split(/\s+/);
    expect(clases).toContain("w-(--control-h)");
    expect(clases).toContain("px-0");
    expect(clases.filter((c) => /^px-/.test(c))).toEqual(["px-0"]);
  });

  it("el tamaño por defecto conserva su relleno", () => {
    expect(
      variantes({ size: "default" })
        .split(/\s+/)
        .filter((c) => /^px-/.test(c)),
    ).toEqual(["px-3"]);
  });
});
