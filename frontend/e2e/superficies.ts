// Apoyo de las pruebas de las superficies de IA (SPEC-020): errores de consola, revisión de accesibilidad, desborde y
// términos vetados, y capturas opcionales para revisión visual.
import AxeBuilder from "@axe-core/playwright";
import { expect, type Page } from "@playwright/test";
import { readFileSync } from "node:fs";
import { join } from "node:path";

const CAPTURAS = process.env.CAPTURAS;

export const MEDIDAS = [
  { width: 390, height: 800 },
  { width: 1440, height: 900 },
] as const;

function vetados(): RegExp[] {
  const texto = readFileSync(join(process.cwd(), "..", "tools", "policy", "ui-terms.txt"), "utf8");
  return texto
    .split(/\r?\n/)
    .filter((l) => l.trim() && !l.startsWith("#"))
    .map((l) => {
      const patron = l.split("|").slice(1).join("|");
      return new RegExp(patron.replace(/\(\?-i:/g, "(?:"), patron.includes("(?-i:") ? "" : "i");
    });
}

export function escuchar(page: Page) {
  const errores: string[] = [];
  page.on("console", (m) => {
    // El navegador anota como error toda respuesta 4xx esperada (sin resumen todavía, segundo factor requerido).
    if (m.type() === "error" && !/status of (403|404|409)/.test(m.text())) errores.push(m.text());
  });
  page.on("pageerror", (e) => errores.push(e.message));
  return errores;
}

export async function revisar(page: Page, errores: string[]) {
  await page.waitForTimeout(250); // Las entradas de 150 ms terminan antes de medir el contraste.
  const axe = await new AxeBuilder({ page }).withTags(["wcag2a", "wcag2aa", "wcag21aa", "wcag22aa"]).analyze();
  expect(axe.violations.filter((v) => v.impact === "serious" || v.impact === "critical").map((v) => v.id)).toEqual([]);
  const medidas = await page.evaluate(() => ({
    horizontal: document.documentElement.scrollWidth - window.innerWidth,
    texto: [
      document.body.innerText,
      ...[...document.querySelectorAll("[aria-label]")].map((e) => e.getAttribute("aria-label") ?? ""),
    ].join("\n"),
  }));
  expect(medidas.horizontal).toBeLessThanOrEqual(0);
  expect(
    vetados()
      .filter((re) => re.test(medidas.texto))
      .map(String),
  ).toEqual([]);
  expect(medidas.texto).not.toMatch(/00000000-0000|Amazon|AWS/);
  expect(errores).toEqual([]);
}

/** Con `CAPTURAS` definido guarda la vista completa (alarga la ventana un momento: el contenido se desplaza por dentro). */
export async function capturar(page: Page, nombre: string, alto = 2200) {
  if (!CAPTURAS) return;
  const antes = page.viewportSize()!;
  await page.setViewportSize({ width: antes.width, height: Math.max(antes.height, alto) });
  await page.waitForTimeout(250);
  await page.screenshot({ path: join(CAPTURAS, `${nombre}.png`), scale: "css" });
  await page.setViewportSize(antes);
}

/** Repite la revisión y la captura con el tema oscuro del sistema. */
export async function enOscuro(page: Page, errores: string[], nombre: string, alto?: number) {
  await page.emulateMedia({ colorScheme: "dark" });
  await revisar(page, errores);
  await capturar(page, nombre, alto);
  await page.emulateMedia({ colorScheme: "light" });
}
