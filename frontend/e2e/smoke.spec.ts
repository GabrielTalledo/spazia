// Humo de la interfaz a 390 px por rol (SPEC-005 T7): axe, consola, términos vetados, desplazamiento y menú.
// La sesión se intercepta en el borde de la red; los textos esperados salen del catálogo, no de literales.
import AxeBuilder from "@axe-core/playwright";
import { expect, test, type Page } from "@playwright/test";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { t } from "../src/i18n";
import { menuIn } from "../src/app/routeList";
import { PRESETS, STORAGE_KEY } from "../src/theme/prefs";
import { conPanel, conSesion, type Rol } from "./apoyo";
import { rutasDeLaInterfaz } from "./rutas";

const ROLES: Rol[] = ["user", "operator", "admin"];

/** Términos vetados de tools/policy/ui-terms.txt, convertidos a expresiones de JavaScript. */
function terminosVetados(): { categoria: string; re: RegExp }[] {
  const texto = readFileSync(join(process.cwd(), "..", "tools", "policy", "ui-terms.txt"), "utf8");
  return texto
    .split(/\r?\n/)
    .filter((l) => l.trim() && !l.startsWith("#"))
    .map((l) => {
      const [categoria, ...resto] = l.split("|");
      const patron = resto.join("|");
      const distingue = patron.includes("(?-i:");
      const limpio = patron.replace(/\(\?-i:/g, "(?:");
      return { categoria, re: new RegExp(limpio, distingue ? "" : "i") };
    });
}

async function textoVisible(page: Page): Promise<string> {
  return page.evaluate(() => {
    const etiquetas = [...document.querySelectorAll("[aria-label],[title],[placeholder],[alt]")].flatMap((e) =>
      ["aria-label", "title", "placeholder", "alt"].map((a) => e.getAttribute(a) ?? ""),
    );
    return [document.body.innerText, document.title, ...etiquetas].join("\n");
  });
}

async function abrirMenu(page: Page) {
  await page.getByRole("button", { name: t("shell.openMenu") }).click();
}

for (const rol of ROLES) {
  test.describe(`rol ${rol}`, () => {
    test("el panel cumple accesibilidad, consola, términos y ancho", async ({ page }) => {
      const errores: string[] = [];
      page.on("console", (m) => m.type() === "error" && errores.push(m.text()));
      page.on("pageerror", (e) => errores.push(e.message));
      await conSesion(page, rol);
      await conPanel(page);
      await page.goto("/panel");
      await expect(page.getByRole("heading", { level: 1, name: "Cancha Norte" })).toBeVisible();
      await expect(page.getByRole("list", { name: t("panel.conditions") }).getByText(t("panel.noData"))).toHaveCount(0);

      const axe = await new AxeBuilder({ page }).withTags(["wcag2a", "wcag2aa", "wcag21aa", "wcag22aa"]).analyze();
      const graves = axe.violations.filter((v) => v.impact === "serious" || v.impact === "critical");
      expect(graves.map((v) => `${v.id}: ${v.help}`)).toEqual([]);

      const texto = await textoVisible(page);
      const hallados = terminosVetados()
        .filter((v) => v.re.test(texto))
        .map((v) => `${v.categoria}: ${v.re}`);
      expect(hallados).toEqual([]);

      const { ancho, visible } = await page.evaluate(() => ({
        ancho: document.documentElement.scrollWidth,
        visible: window.innerWidth,
      }));
      expect(ancho).toBeLessThanOrEqual(visible);
      expect(errores).toEqual([]);
    });

    test("el menú ofrece solo lo construido y permitido", async ({ page }) => {
      await conSesion(page, rol);
      await conPanel(page);
      await page.goto("/panel");
      await abrirMenu(page);
      const nav = page.getByRole("navigation");
      const todas = await rutasDeLaInterfaz();
      const menu = menuIn(rol, todas);
      for (const r of todas) {
        const visible = menu.some((m) => m.path === r.path);
        await expect(nav.getByRole("link", { name: t(r.label), exact: true })).toHaveCount(visible ? 1 : 0);
      }
      await page.keyboard.press("Escape");
      await expect(page.getByRole("button", { name: t("shell.openMenu") })).toBeVisible();
    });
  });
}

test("una sección prohibida para el rol lo dice con claridad", async ({ page }) => {
  await conSesion(page, "user");
  await page.goto("/admin/users");
  // Una ruta no permitida se trata como inexistente (R7, IUI-F0-03): mismo contenido y título que /nope.
  await expect(page.getByText(t("state.notFound"), { exact: true }).first()).toBeVisible();
  await expect(page).toHaveTitle(t("app.titleFormat", { page: t("state.notFound") }));
});

test("toda sección del menú tiene su vista y ninguna queda en el estado vacío de preparación", async ({ page }) => {
  // El estado vacío diseñado de la guarda sin vista se cubre en src/app/RouteGate.test.tsx; aquí se comprueba que
  // ninguna entrada que el menú ofrece al administrador cae en él, con axe en cada vista.
  test.setTimeout(120_000);
  // Respaldo para lo que cada vista pida sin núcleo detrás; la sesión y el panel, registrados después, tienen prioridad.
  await page.route("**/api/v1/**", (ruta) =>
    ruta.fulfill({
      status: 404,
      json: { title: "No encontrado", status: 404 },
      contentType: "application/problem+json",
    }),
  );
  await conSesion(page, "admin");
  await conPanel(page);
  const rutas = menuIn("admin", await rutasDeLaInterfaz());
  expect(rutas.length).toBeGreaterThan(0);
  const sinVista: string[] = [];
  const graves: string[] = [];
  for (const r of rutas) {
    await page.goto(r.path);
    await expect(page.getByRole("button", { name: t("shell.openMenu") })).toBeVisible();
    if ((await page.getByText(t("state.notReady"), { exact: true }).count()) > 0) sinVista.push(r.path);
    const axe = await new AxeBuilder({ page }).withTags(["wcag2a", "wcag2aa", "wcag21aa", "wcag22aa"]).analyze();
    graves.push(
      ...axe.violations
        .filter((v) => v.impact === "serious" || v.impact === "critical")
        .map((v) => `${r.path} ${v.id}: ${v.help}`),
    );
  }
  expect(sinVista).toEqual([]);
  expect(graves).toEqual([]);
});

test("sin sesión se redirige al ingreso", async ({ page }) => {
  await page.route("**/api/v1/me", (ruta) => ruta.fulfill({ status: 401, json: { title: "x" } }));
  await page.goto("/panel");
  await expect(page).toHaveURL(/\/login$/);
});

test("las cifras usan ancho tabular", async ({ page }) => {
  await conSesion(page, "admin");
  await conPanel(page);
  await page.goto("/panel");
  const anchos = await page.evaluate(() => {
    const medir = (texto: string) => {
      const e = document.createElement("span");
      e.className = "num";
      e.textContent = texto;
      e.style.position = "absolute";
      document.body.append(e);
      const w = e.getBoundingClientRect().width;
      e.remove();
      return w;
    };
    return [medir("1111"), medir("8888")];
  });
  expect(Math.abs(anchos[0] - anchos[1])).toBeLessThan(0.5);
});

for (const [nombre, preset] of [
  ["spazia", PRESETS.spazia],
  ["clasico", PRESETS.classic],
] as const) {
  test(`captura del panel a 390 px con el preajuste ${nombre}`, async ({ page }) => {
    await page.addInitScript(
      ([clave, valor]) => localStorage.setItem(clave, valor),
      [STORAGE_KEY, JSON.stringify({ v: 1, ...preset, mode: "light" })],
    );
    await conSesion(page, "admin");
    await conPanel(page);
    await page.goto("/panel");
    await expect(page.getByRole("heading", { level: 1, name: "Cancha Norte" })).toBeVisible();
    await expect(page.locator("html")).toHaveAttribute("data-radius", preset.radius);
    const caja = await page.getByRole("button", { name: t("shell.openMenu") }).boundingBox();
    expect(caja?.width).toBeGreaterThanOrEqual(24);
    expect(caja?.height).toBeGreaterThanOrEqual(24);
    await page.screenshot({ path: `e2e/.resultados/panel-${nombre}-390.png` });
  });
}
