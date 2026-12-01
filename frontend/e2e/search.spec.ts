// Búsqueda global (CAMBIO-019, mejora 19): Ctrl+K y botón «Búsqueda», resultados en palabras según el rol, teclado, foco,
// accesibilidad y paso del texto al asistente sin enviarlo. La API se intercepta en el borde de la red.
import AxeBuilder from "@axe-core/playwright";
import { expect, test, type Page } from "@playwright/test";
import { join } from "node:path";
import { t } from "../src/i18n";
import { searchMessages } from "../src/features/search/messages";
import { ESPACIO_SLUG, alertasDeEjemplo, conPanel, conSesion, type Rol } from "./apoyo";

const CAPTURAS = process.env.CAPTURAS;
const dialogo = (page: Page) => page.getByRole("dialog", { name: searchMessages["search.title"] });
const campo = (page: Page) => page.getByRole("combobox", { name: searchMessages["search.input"] });

async function preparar(page: Page, rol: Rol) {
  const pedidas: string[] = [];
  const errores: string[] = [];
  page.on("pageerror", (e) => errores.push(e.message));
  page.on("request", (r) => pedidas.push(`${r.method()} ${new URL(r.url()).pathname}`));
  await conSesion(page, rol);
  await conPanel(page, { alertas: alertasDeEjemplo() });
  await page.route("**/api/v1/nodes**", (ruta) => ruta.fulfill({ json: { items: [], next_cursor: null } }));
  await page.route("**/api/v1/me/reservations**", (ruta) => ruta.fulfill({ json: { items: [], next_cursor: null } }));
  await page.route("**/api/v1/assistant/**", (ruta) =>
    ruta.fulfill({
      json: ruta.request().url().includes("/quota")
        ? {
            mode: "ai",
            reason: null,
            role: rol,
            questions_limit: 5,
            questions_used: 0,
            questions_remaining: 5,
            resets_at: "2026-11-29T05:00:00Z",
          }
        : { items: [], next_cursor: null },
    }),
  );
  await page.goto("/panel");
  await expect(page.getByRole("heading", { level: 1, name: "Cancha Norte" })).toBeVisible();
  return { pedidas, errores };
}

for (const medida of [
  { width: 390, height: 800 },
  { width: 1366, height: 768 },
]) {
  test(`operador busca, navega con el teclado y cumple accesibilidad a ${medida.width} px`, async ({ page }) => {
    await page.setViewportSize(medida);
    const { errores } = await preparar(page, "operator");
    const boton = page.getByRole("button", { name: t("shell.search") });

    await boton.click();
    await expect(campo(page)).toBeFocused();
    await expect(
      dialogo(page)
        .getByRole("option", { name: /Alerta de severidad/ })
        .first(),
    ).toHaveCount(0);
    await campo(page).fill("alerta");
    await expect(
      dialogo(page)
        .getByRole("option", { name: /Alerta de severidad/ })
        .first(),
    ).toBeVisible();
    await expect(dialogo(page).getByRole("status")).toContainText("resultado");
    await page.waitForTimeout(250);
    const axe = await new AxeBuilder({ page }).withTags(["wcag2a", "wcag2aa", "wcag21aa", "wcag22aa"]).analyze();
    expect(axe.violations.filter((v) => v.impact === "serious" || v.impact === "critical").map((v) => v.id)).toEqual(
      [],
    );
    expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth)).toBeLessThanOrEqual(0);
    if (CAPTURAS) await page.screenshot({ path: join(CAPTURAS, `search-${medida.width}.png`), scale: "css" });

    await page.keyboard.press("Escape");
    await expect(dialogo(page)).toBeHidden();
    await expect(boton).toBeFocused();

    await page.keyboard.press("Control+k");
    await campo(page).fill("estadis");
    await page.keyboard.press("Enter");
    await expect(page).toHaveURL(/\/ops\/stats/);
    expect(errores).toEqual([]);
  });
}

test("la persona usuaria no consulta nodos ni alertas y lleva su texto al asistente sin enviarlo", async ({ page }) => {
  await page.setViewportSize({ width: 1366, height: 768 });
  const { pedidas, errores } = await preparar(page, "user");
  expect(pedidas.some((p) => p.includes("/me/reservations"))).toBe(false);
  pedidas.length = 0;
  await page.keyboard.press("Control+k");
  await campo(page).fill(`${ESPACIO_SLUG} xyzzy`);
  await expect(dialogo(page).getByRole("option", { name: new RegExp(searchMessages["search.ask"]) })).toBeVisible();
  await page.keyboard.press("Enter");
  await expect(page).toHaveURL(/\/assistant/);
  await page.waitForTimeout(1500);
  expect(errores).toEqual([]);
  if (CAPTURAS) await page.screenshot({ path: join(CAPTURAS, "search-assistant.png"), scale: "css" });
  await expect(page.getByRole("textbox")).toHaveValue(`${ESPACIO_SLUG} xyzzy`);
  expect(pedidas.filter((p) => p.endsWith("/api/v1/nodes"))).toEqual([]);
  expect(pedidas.filter((p) => p.startsWith("POST"))).toEqual([]);
});
