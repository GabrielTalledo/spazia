// Pruebas de preferencias: validación por campo, preajustes y coincidencia con el guion previo al pintado.
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";
import { DEFAULT_PREFS, OPTIONS, PRESETS, applyPrefs, loadPrefs, parsePrefs, savePrefs } from "./prefs";

describe("parsePrefs", () => {
  it("devuelve los valores por defecto ante datos nulos o corruptos", () => {
    expect(parsePrefs(null)).toEqual(DEFAULT_PREFS);
    expect(parsePrefs("x")).toEqual(DEFAULT_PREFS);
  });
  it("conserva lo válido y descarta campo por campo lo inválido", () => {
    const p = parsePrefs({ accent: "indigo", density: "enorme", sidebarCollapsed: true });
    expect(p.accent).toBe("indigo");
    expect(p.density).toBe(DEFAULT_PREFS.density);
    expect(p.sidebarCollapsed).toBe(true);
  });
  it("todos los preajustes son válidos", () => {
    for (const preset of Object.values(PRESETS)) expect(parsePrefs(preset)).toEqual(preset);
  });
});

describe("almacenamiento", () => {
  it("guarda y recupera", () => {
    const memoria = new Map<string, string>();
    const almacen = {
      getItem: (k: string) => memoria.get(k) ?? null,
      setItem: (k: string, v: string) => void memoria.set(k, v),
    };
    savePrefs(almacen, PRESETS.classic);
    expect(loadPrefs(almacen)).toEqual(PRESETS.classic);
  });
  it("tolera un almacenamiento roto", () => {
    expect(loadPrefs({ getItem: () => "{no es json" })).toEqual(DEFAULT_PREFS);
    expect(loadPrefs(null)).toEqual(DEFAULT_PREFS);
  });
});

describe("applyPrefs", () => {
  it("resuelve el modo del sistema y reduce el movimiento", () => {
    const raiz = document.createElement("html");
    applyPrefs(DEFAULT_PREFS, raiz, { prefersDark: true, reducedMotion: true });
    expect(raiz.getAttribute("data-mode")).toBe("dark");
    expect(raiz.getAttribute("data-motion")).toBe("reduced");
    expect(raiz.getAttribute("data-font-display")).toBe(DEFAULT_PREFS.fontBody);
  });
});

describe("guion previo al pintado", () => {
  const fuente = readFileSync(join(process.cwd(), "src/theme/prepaint.js"), "utf8");
  const claves = [
    "mode",
    "accent",
    "fontBody",
    "fontDisplay",
    "textSize",
    "radius",
    "corner",
    "density",
    "depth",
    "motion",
    "sidebarLayout",
    "contentWidth",
    "backdrop",
  ] as const;
  it("repite los valores permitidos de prefs.ts", () => {
    for (const clave of claves) {
      const bloque = new RegExp(`\\b${clave}: \\[([^\\]]*)\\]`).exec(fuente);
      expect(bloque, clave).not.toBeNull();
      const valores = [...(bloque?.[1] ?? "").matchAll(/"([^"]+)"/g)].map((m) => m[1]);
      expect(valores, clave).toEqual([...OPTIONS[clave]]);
    }
  });
  it("repite los valores por defecto", () => {
    const d = /var D = \{([^}]*)\}/.exec(fuente)?.[1] ?? "";
    const pares = [...d.matchAll(/(\w+): "([^"]+)"/g)];
    expect(pares).toHaveLength(claves.length);
    for (const m of pares) expect(DEFAULT_PREFS[m[1] as keyof typeof DEFAULT_PREFS], m[1]).toBe(m[2]);
  });
});
