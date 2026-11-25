// Control de tokens (SPEC-004): contraste recalculado desde tokens.css y ausencia de colores literales en los componentes.
import { readFileSync, readdirSync, statSync } from "node:fs";
import { join } from "node:path";
import { describe, expect, it } from "vitest";

const css = readFileSync(join(process.cwd(), "src/theme/tokens.css"), "utf8");

function bloque(selector: string): Record<string, string> {
  const inicio = css.indexOf(`${selector} {`);
  const fin = css.indexOf("}", inicio);
  const salida: Record<string, string> = {};
  for (const m of css.slice(inicio, fin).matchAll(/(--[\w-]+):\s*([^;]+);/g)) salida[m[1]] = m[2].trim();
  return salida;
}

const claro = bloque(":root");
const oscuro = { ...claro, ...bloque('[data-mode="dark"]') };

function valor(mapa: Record<string, string>, nombre: string, nivel = 0): string {
  const v = mapa[nombre];
  const ref = /^var\((--[\w-]+)\)$/.exec(v ?? "");
  if (ref && nivel < 5) return valor(mapa, ref[1], nivel + 1);
  return v;
}

function luminancia(hex: string): number {
  const c = [1, 3, 5].map((i) => parseInt(hex.slice(i, i + 2), 16) / 255);
  const [r, g, b] = c.map((x) => (x <= 0.03928 ? x / 12.92 : ((x + 0.055) / 1.055) ** 2.4));
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}
function contraste(a: string, b: string): number {
  const [x, y] = [luminancia(a), luminancia(b)].sort((p, q) => q - p);
  return (x + 0.05) / (y + 0.05);
}

describe("contraste AA (4.5:1) recalculado desde tokens.css", () => {
  const pares: [string, string][] = [
    ["--fg", "--bg"],
    ["--fg", "--surface"],
    ["--fg-2", "--surface"],
    ["--fg-3", "--surface"],
    ["--accent", "--surface"],
  ];
  for (const [modo, mapa] of [
    ["claro", claro],
    ["oscuro", oscuro],
  ] as const) {
    for (const [fg, bg] of pares) {
      it(`${fg} sobre ${bg} en modo ${modo}`, () => {
        const a = valor(mapa, fg);
        const b = valor(mapa, bg);
        expect(a, fg).toMatch(/^#[0-9a-f]{6}$/i);
        expect(b, bg).toMatch(/^#[0-9a-f]{6}$/i);
        expect(contraste(a, b)).toBeGreaterThanOrEqual(4.5);
      });
    }
  }
});

function archivos(dir: string): string[] {
  return readdirSync(dir).flatMap((n) => {
    const ruta = join(dir, n);
    return statSync(ruta).isDirectory() ? archivos(ruta) : [ruta];
  });
}

describe("sin colores literales fuera de los tokens", () => {
  it("los componentes no usan colores hexadecimales ni rgb()", () => {
    const raiz = join(process.cwd(), "src");
    const fuentes = archivos(raiz).filter(
      (f) => /\.(tsx?|css)$/.test(f) && !/\.test\.|tokens\.css|schema\.d\.ts/.test(f),
    );
    expect(fuentes.length).toBeGreaterThan(5);
    for (const f of fuentes) {
      expect(readFileSync(f, "utf8"), f).not.toMatch(/#[0-9a-fA-F]{3,8}\b|rgba?\(/);
    }
  });
});
