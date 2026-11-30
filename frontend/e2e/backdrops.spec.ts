// Fondos animados y primera carga (FE-206, DLT-051): descarga al activar, quietud con movimiento reducido y con la
// pestaña oculta, sin desborde ni violaciones de la política, con contraste AA; y cifras tabulares de las fuentes nuevas.
import { expect, test, type Page } from "@playwright/test";
import { identityMessages as texto } from "../src/features/identity/messages";
import { conSesion } from "./apoyo";
import { capturar, enOscuro, escuchar, revisar } from "./superficies";

const FONDOS = ["nodes", "contours", "halos", "daylight"] as const;
/** Texto que solo trae el fragmento de cada fondo (guion u hoja). */
const HUELLAS = { nodes: "destination-out", contours: "#version 300 es", halos: "sp-drift", daylight: "sp-breathe" };

async function violaciones(page: Page) {
  await page.addInitScript(() => {
    const w = window as unknown as { violaciones: string[] };
    w.violaciones = [];
    document.addEventListener("securitypolicyviolation", (e) => w.violaciones.push(e.effectiveDirective));
  });
  return () => page.evaluate(() => (window as unknown as { violaciones: string[] }).violaciones);
}

const opcion = (page: Page, rotulo: string) =>
  page.getByRole("radiogroup", { name: texto["pref.backdrop"] }).getByRole("radio", { name: rotulo });

/** Sin núcleo detrás: lo que la sesión interceptada no responde queda como no encontrado. */
async function abrir(page: Page) {
  await page.route("**/api/v1/**", (ruta) => ruta.fulfill({ status: 404, json: {} }));
  await conSesion(page, "user");
}

test("la primera carga muestra el nombre y deja paso al contenido", async ({ page }) => {
  const leer = await violaciones(page);
  await abrir(page);
  let soltar = () => {};
  const espera = new Promise<void>((resolver) => (soltar = resolver));
  await page.route("**/assets/index-*.js", async (ruta) => {
    await espera;
    await ruta.continue();
  });
  await page.goto("/profile", { waitUntil: "commit" });
  const carga = page.getByRole("status", { name: "Cargando Spazia" });
  await expect(carga).toHaveText("Spazia");
  await capturar(page, "carga-390", 800);
  await page.emulateMedia({ reducedMotion: "reduce" });
  await expect(carga.locator("p")).toHaveCSS("animation-name", "none");
  soltar();
  await expect(opcion(page, texto["pref.backdrop.none"])).toBeVisible();
  await expect(carga).toHaveCount(0);
  expect(await leer()).toEqual([]);
});

test("cada fondo se descarga al activarlo, no desborda y se retira con «Ninguno»", async ({ page }) => {
  test.slow(); // recorre cuatro fondos en dos anchos y dos modos, con axe en cada uno
  const errores = escuchar(page);
  const leer = await violaciones(page);
  const bajados = new Set<string>();
  page.on("response", async (r) => {
    if (!/\/assets\/.+\.(js|css)$/.test(r.url())) return;
    const cuerpo = await r.text().catch(() => "");
    FONDOS.filter((f) => cuerpo.includes(HUELLAS[f])).forEach((f) => bajados.add(f));
  });
  await abrir(page);
  await page.goto("/profile");
  await expect(opcion(page, texto["pref.backdrop.none"])).toHaveAttribute("aria-checked", "true");
  await page.waitForLoadState("networkidle");
  expect([...bajados]).toEqual([]);
  const capa = page.locator("body > .sp-backdrop");
  for (const ancho of [390, 1366]) {
    await page.setViewportSize({ width: ancho, height: 768 });
    for (const fondo of FONDOS) {
      await opcion(page, texto[`pref.backdrop.${fondo}`]).click();
      await expect(capa).toHaveClass(new RegExp(`sp-${fondo}`));
      await expect(capa).toHaveAttribute("data-running", "");
      await expect(page.locator("html")).toHaveAttribute("data-backdrop", fondo);
      // Solo se han pedido los fondos activados hasta ahora.
      const pedidos = ancho === 390 ? FONDOS.slice(0, FONDOS.indexOf(fondo) + 1) : FONDOS;
      await expect.poll(() => [...bajados]).toEqual([...pedidos]);
      await revisar(page, errores);
      await capturar(page, `fondo-${fondo}-${ancho}`, 768);
      await enOscuro(page, errores, `fondo-${fondo}-${ancho}-oscuro`, 768);
    }
  }
  await opcion(page, texto["pref.backdrop.none"]).click();
  await expect(capa).toHaveCount(0);
  await expect(page.locator("html")).not.toHaveAttribute("data-backdrop-live");
  expect(await leer()).toEqual([]);
});

test("si la descarga de un fondo falla, no hay errores y se puede volver a «Ninguno»", async ({ page }) => {
  const fallos: Error[] = [];
  page.on("pageerror", (e) => fallos.push(e));
  await abrir(page);
  await page.goto("/profile");
  await page.waitForLoadState("networkidle");
  let cortados = 0;
  await page.route(/\/assets\/.+\.(js|css)$/, (ruta) => {
    cortados += 1;
    return ruta.abort();
  });
  await opcion(page, texto["pref.backdrop.halos"]).click();
  await expect.poll(() => cortados).toBeGreaterThan(0);
  const capa = page.locator("body > .sp-backdrop");
  await expect(capa).not.toHaveAttribute("data-running");
  await opcion(page, texto["pref.backdrop.none"]).click();
  await expect(capa).toHaveCount(0);
  expect(fallos).toEqual([]);
});

test("el fondo guardado se aplica al cargar y queda quieto con la pestaña oculta o movimiento reducido", async ({
  page,
}) => {
  await abrir(page);
  await page.addInitScript(() => window.localStorage.setItem("spazia.prefs.v1", '{"v":1,"backdrop":"halos"}'));
  await page.goto("/profile");
  const capa = page.locator("body > .sp-backdrop");
  const halo = capa.locator("i").first();
  await expect(capa).toHaveAttribute("data-running", "");
  await expect(halo).toHaveCSS("animation-play-state", "running");
  const ocultar = (oculta: boolean) =>
    page.evaluate((valor) => {
      Object.defineProperty(document, "hidden", { configurable: true, get: () => valor });
      document.dispatchEvent(new Event("visibilitychange"));
    }, oculta);
  await ocultar(true);
  await expect(capa).not.toHaveAttribute("data-running");
  await expect(halo).toHaveCSS("animation-play-state", "paused");
  await ocultar(false);
  await expect(capa).toHaveAttribute("data-running", "");
  await page.emulateMedia({ reducedMotion: "reduce" });
  await expect(capa).not.toHaveAttribute("data-running");
  await expect(halo).toHaveCSS("animation-play-state", "paused");
});

test("las fuentes nuevas se eligen y alinean las cifras", async ({ page }) => {
  const errores = escuchar(page);
  await abrir(page);
  await page.setViewportSize({ width: 1366, height: 768 });
  await page.goto("/profile");
  const grupo = page.getByRole("radiogroup", { name: texto["pref.fontBody"] });
  for (const fuente of ["space-grotesk", "sora", "outfit", "google-sans-flex"] as const) {
    await grupo.getByRole("radio", { name: texto[`pref.font.${fuente}`] }).click();
    await expect(page.locator("html")).toHaveAttribute("data-font", fuente);
    const anchos = await page.evaluate(async () => {
      const familia = getComputedStyle(document.body).fontFamily;
      // Solo la familia principal: la de reserva usa una fuente local que no todo sistema tiene.
      await document.fonts.load(`16px ${familia.split(",")[0]}`);
      return ["1111111111", "0000000000"].map((cifras) => {
        const muestra = document.body.appendChild(document.createElement("span"));
        muestra.className = "num";
        muestra.textContent = cifras;
        const ancho = muestra.getBoundingClientRect().width;
        muestra.remove();
        return ancho;
      });
    });
    expect(Math.abs(anchos[0] - anchos[1]), fuente).toBeLessThan(0.5);
  }
  await page.getByRole("button", { name: "Sora con Inter" }).click();
  await expect(page.locator("html")).toHaveAttribute("data-font-display", "sora");
  await expect(page.locator("html")).toHaveAttribute("data-font", "inter");
  await revisar(page, errores);
  await capturar(page, "apariencia-1366", 1500);
});
