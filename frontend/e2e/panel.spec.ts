// Panel del espacio (SPEC-008 R3 a R13, LOTE-F1-09 T6): criterios 1 a 6 de la guía de interfaz a tres anchos, claro y oscuro, «Clásico» y acento no predeterminado.
// La API se simula en el borde de la red (e2e/apoyo.ts); los textos esperados salen del catálogo.
import AxeBuilder from "@axe-core/playwright";
import { expect, test, type Page } from "@playwright/test";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { t } from "../src/i18n";
import { PRESETS, STORAGE_KEY } from "../src/theme/prefs";
import { ESPACIO_SLUG, conPanel, conSesion, type OpcionesPanel } from "./apoyo";

const ANCHOS = [
  { nombre: "1366", width: 1366, height: 768 },
  { nombre: "1920", width: 1920, height: 1080 },
  { nombre: "390", width: 390, height: 800 },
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

async function abrir(page: Page, prefs: object, op: OpcionesPanel = {}) {
  await page.addInitScript(
    ([clave, valor]) => localStorage.setItem(clave, valor),
    [STORAGE_KEY, JSON.stringify({ v: 1, ...prefs })],
  );
  await conSesion(page, "user");
  await conPanel(page, op);
  await page.goto(`/panel?space=${ESPACIO_SLUG}`);
  await expect(page.getByRole("heading", { level: 1, name: "Cancha Norte" })).toBeVisible();
  await expect(page.locator("canvas").first()).toBeVisible();
}

for (const ancho of ANCHOS) {
  for (const modo of ["light", "dark"] as const) {
    test(`criterios 1 a 6 a ${ancho.nombre} px en modo ${modo}`, async ({ page }) => {
      const errores: string[] = [];
      page.on("console", (m) => m.type() === "error" && errores.push(m.text()));
      page.on("pageerror", (e) => errores.push(e.message));
      await page.setViewportSize({ width: ancho.width, height: ancho.height });
      await abrir(page, { ...PRESETS.spazia, mode: modo });
      await expect(page.locator("canvas")).toHaveCount(3);

      // 3. Accesibilidad: ninguna violación grave o crítica.
      const axe = await new AxeBuilder({ page }).withTags(["wcag2a", "wcag2aa", "wcag21aa", "wcag22aa"]).analyze();
      expect(axe.violations.filter((v) => v.impact === "serious" || v.impact === "critical").map((v) => v.id)).toEqual(
        [],
      );

      // 1 y 2. Sin desplazamiento vertical a 1366 y 1920 (condiciones, ocupación y gráfico del día); 0 px horizontal siempre.
      const medidas = await page.evaluate(() => {
        const main = document.getElementById("main");
        return {
          sobra: (main?.scrollHeight ?? 0) - (main?.clientHeight ?? 0),
          horizontal: document.documentElement.scrollWidth - window.innerWidth,
        };
      });
      expect(medidas.horizontal).toBeLessThanOrEqual(0);
      if (ancho.width >= 1366) expect(medidas.sobra).toBeLessThanOrEqual(1);

      // 6. Sin términos vetados ni identificadores internos.
      const texto = await page.evaluate(() =>
        [
          document.body.innerText,
          document.title,
          ...[...document.querySelectorAll("[aria-label],[title]")].map(
            (e) => e.getAttribute("aria-label") ?? e.getAttribute("title") ?? "",
          ),
        ].join("\n"),
      );
      expect(
        vetados()
          .filter((re) => re.test(texto))
          .map(String),
      ).toEqual([]);
      expect(errores).toEqual([]);
      await page.screenshot({ path: `e2e/.resultados/panel-${ancho.nombre}-${modo}.png` });
    });
  }
}

test("«Sin dato» muestra borde discontinuo y la edad, nunca 0", async ({ page }) => {
  await abrir(page, PRESETS.spazia, { sinTemperatura: true });
  const celda = page.getByRole("button", { name: new RegExp(t("variable.tempC")) });
  await expect(celda).toContainText(t("panel.noData"));
  await expect(celda).toContainText(t("panel.lastData", { age: t("age.hours", { n: 3 }) }));
  await expect(celda).not.toContainText(/\b0\b/);
  expect(await celda.evaluate((e) => getComputedStyle(e).borderStyle)).toBe("dashed");
});

test("el índice UV lleva «orientativo» junto a su valor", async ({ page }) => {
  await abrir(page, PRESETS.spazia);
  const celda = page.getByRole("button", { name: new RegExp(t("variable.uvIndex")) });
  await expect(celda).toContainText(t("panel.orientativeValue"));
});

test("el resumen del día muestra la completitud junto a Mín, Prom y Máx", async ({ page }) => {
  await abrir(page, PRESETS.spazia);
  await expect(page.getByText(/Mín .* · Prom .* · Máx .*· \d+ % de lecturas/).first()).toBeVisible();
});

test("la ocupación muestra nivel, rango y calidad; sin conteo, «Sin dato»", async ({ page }) => {
  await abrir(page, PRESETS.spazia, { calidad: "low_confidence" });
  const modulo = page.getByRole("region", { name: t("occ.title"), exact: true });
  await expect(modulo).toContainText(t("occ.level.medium"));
  await expect(modulo).toContainText("26–34 personas");
  await expect(modulo).toContainText(t("occ.quality", { quality: t("occ.quality.lowConfidence") }));
  await expect(modulo.getByRole("img", { name: t("occ.ring", { pct: 25, capacity: 120 }) })).toBeVisible();

  const otra = await page.context().newPage();
  await abrir(otra, PRESETS.spazia, { sinConteo: true });
  await expect(otra.getByRole("region", { name: t("occ.title"), exact: true })).toContainText(t("panel.noData"));
});

test("el historial cambia de rango, rotula la granularidad y deja huecos como «Sin dato»", async ({ page }) => {
  await abrir(page, PRESETS.spazia);
  const historial = page.getByRole("region", { name: t("hist.title") });
  await historial.getByRole("button", { name: t("hist.range.1y") }).click();
  await expect(historial.getByText(t("hist.gran.day"))).toBeVisible();
  await expect(page).toHaveURL(/range=1y/);
  await historial.getByText(t("chart.viewData")).click();
  const filas = historial.getByRole("row");
  expect(await filas.count()).toBeLessThanOrEqual(501);
  await expect(historial.getByRole("cell", { name: t("panel.noData") }).first()).toBeVisible();
  for (const r of ["1h", "1d", "7d", "30d"] as const) {
    await historial.getByRole("button", { name: t(`hist.range.${r}`) }).click();
    await expect(page).toHaveURL(new RegExp(`range=${r}`));
  }
});

test("las ventanas de las series caen en la rejilla de 5 min (X-19)", async ({ page }) => {
  const ventanas: string[] = [];
  page.on("request", (r) => {
    const u = new URL(r.url());
    if (u.pathname.endsWith("/series")) ventanas.push(u.searchParams.get("to") ?? "", u.searchParams.get("from") ?? "");
  });
  await abrir(page, PRESETS.spazia);
  expect(ventanas.length).toBeGreaterThan(0);
  for (const v of ventanas) expect(Date.parse(v) % 300_000).toBe(0);
});

test("teclado: una celda se activa con Intro y la variable queda en la dirección", async ({ page }) => {
  await abrir(page, PRESETS.spazia);
  const celda = page.getByRole("button", { name: new RegExp(t("variable.rh")) });
  await celda.focus();
  await page.keyboard.press("Enter");
  await expect(page).toHaveURL(/var=rh/);
  await expect(celda).toHaveAttribute("aria-pressed", "true");
});

test("«Clásico» con acento y densidad no predeterminados cumple axe y sin desplazamiento horizontal", async ({
  page,
}) => {
  await page.setViewportSize({ width: 1366, height: 768 });
  await abrir(page, { ...PRESETS.classic, accent: "terracota", density: "roomy", mode: "dark" });
  const axe = await new AxeBuilder({ page }).withTags(["wcag2a", "wcag2aa", "wcag22aa"]).analyze();
  expect(axe.violations.filter((v) => v.impact === "serious" || v.impact === "critical").map((v) => v.id)).toEqual([]);
  expect(await page.evaluate(() => document.documentElement.scrollWidth - window.innerWidth)).toBeLessThanOrEqual(0);
  await page.screenshot({ path: "e2e/.resultados/panel-clasico-1366.png" });
});

test("rendimiento: CLS ≤ 0,1 y LCP ≤ 2,5 s con la API local", async ({ page }) => {
  await page.setViewportSize({ width: 1366, height: 768 });
  await page.addInitScript(() => {
    const w = window as unknown as { __cls: number; __lcp: number };
    w.__cls = 0;
    w.__lcp = 0;
    new PerformanceObserver((l) => {
      for (const e of l.getEntries() as unknown as { value: number; hadRecentInput: boolean }[])
        if (!e.hadRecentInput) w.__cls += e.value;
    }).observe({ type: "layout-shift", buffered: true });
    new PerformanceObserver((l) => {
      const e = l.getEntries().at(-1);
      if (e) w.__lcp = e.startTime;
    }).observe({ type: "largest-contentful-paint", buffered: true });
  });
  await abrir(page, PRESETS.spazia);
  await page.waitForTimeout(500);
  const { cls, lcp } = await page.evaluate(() => {
    const w = window as unknown as { __cls: number; __lcp: number };
    return { cls: w.__cls, lcp: w.__lcp };
  });
  expect(cls).toBeLessThanOrEqual(0.1);
  expect(lcp).toBeLessThanOrEqual(2500);
});
