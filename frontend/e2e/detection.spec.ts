// «Detección» (LOTE-F4-07, SPEC-024, FE-66, FE-67, FE-69, FE-70, FE-103): vista instantánea sin descarga y con cuota, zonas solo
// para administración, parámetros con el error del servidor, campañas, calidad con «sin dato», rol, teclado, axe y 390 px.
import AxeBuilder from "@axe-core/playwright";
import { expect, test, type Page } from "@playwright/test";
import "../src/features/detection/text";
import "../src/features/identity/registerMessages";
import { registerMessages, t } from "../src/i18n";
import { detectionMessages } from "../src/i18n/es/detection";
import { devicesMessages } from "../src/i18n/devices";
import { ESPACIO_ID, conPanel, conSesion, type Rol } from "./apoyo";

registerMessages(devicesMessages);
registerMessages(detectionMessages);
const d = (k: keyof typeof detectionMessages, p?: Record<string, string | number>) => t(k as never, p);

const NODO = "00000000-0000-4000-8000-0000000000b1";
const JPEG = Buffer.from(
  "/9j/4AAQSkZJRgABAQEASABIAAD/2wBDAP//////////////////////////////////////////////////////////////////////////////////////wgALCAABAAEBAREA/8QAFBABAAAAAAAAAAAAAAAAAAAAAP/aAAgBAQABPxA=",
  "base64",
);

interface Estado {
  pedidos: { reason: string; purpose: string }[];
  zonas: unknown[];
  configs: unknown[];
  campanas: unknown[];
  limite429: boolean;
  rechazarConfig: boolean;
  sinZonas?: boolean;
  sinEsquema?: boolean;
}

async function conDeteccion(page: Page, rol: Rol, e: Estado) {
  await conSesion(page, rol);
  await conPanel(page);
  await page.route("**/api/v1/spaces**", async (r) => {
    const req = r.request();
    const ruta = new URL(req.url()).pathname.replace("/api/v1/spaces", "");
    const metodo = req.method();
    if (ruta === "")
      return r.fulfill({
        json: {
          items: [
            { space_id: ESPACIO_ID, name: "Cancha Norte", slug: "cancha-norte", kind: "court", status: "active" },
          ],
          next_cursor: null,
        },
      });
    if (ruta.endsWith("/snapshots") && metodo === "POST") {
      const cuerpo = req.postDataJSON() as { reason: string; purpose: string };
      e.pedidos.push(cuerpo);
      if (e.limite429)
        return r.fulfill({ status: 429, headers: { "Retry-After": "600" }, json: { title: "x", status: 429 } });
      return r.fulfill({
        status: 200,
        contentType: "image/jpeg",
        headers: { "Cache-Control": "no-store" },
        body: JPEG,
      });
    }
    if (ruta.endsWith("/snapshots/quota"))
      return r.fulfill({
        json: {
          hour_used: e.pedidos.length,
          hour_limit: 6,
          day_used: e.pedidos.length,
          day_limit: 20,
          resets_at: new Date(Date.now() + 3_600_000).toISOString(),
        },
      });
    if (ruta.endsWith("/zones/versions")) return r.fulfill({ json: { items: e.zonas } });
    if (ruta.endsWith("/zones") && metodo === "POST") {
      const cuerpo = req.postDataJSON() as { zones: object[] };
      const v = { version: e.zonas.length + 1, zones: cuerpo.zones, created_at: new Date().toISOString() };
      e.zonas.push(v);
      return r.fulfill({ status: 201, json: v });
    }
    if (ruta.endsWith("/validation-campaigns") && metodo === "POST") {
      if (e.sinZonas) return r.fulfill({ status: 409, json: { title: "x", status: 409, code: "zones_not_published" } });
      const cuerpo = req.postDataJSON() as { name: string; node_id: string };
      e.campanas.push({
        campaign_id: "00000000-0000-4000-8000-0000000000c1",
        space_id: ESPACIO_ID,
        node_id: cuerpo.node_id,
        name: cuerpo.name,
        state: "planned",
        model_version: "p@1.0.0",
        zones_version: 1,
        sessions_planned: 3,
        sessions_with_manual: 2,
        coverage: 0.67,
        mae: 1.5,
        mape: 0.1,
        created_at: new Date().toISOString(),
        sessions: [],
      });
      return r.fulfill({ status: 201, json: e.campanas[0] });
    }
    if (ruta.endsWith("/validation-campaigns")) return r.fulfill({ json: { items: e.campanas } });
    if (ruta.includes("/count-quality"))
      return r.fulfill({
        json: {
          items: [
            {
              node_id: NODO,
              day: "2026-11-27",
              samples: 10,
              expected_samples: 12,
              ratios: {
                ok: 0.7,
                low_confidence: 0.1,
                degraded_light: 0,
                skipped: 0,
                fallback: 0,
                error: 0.1,
                missing: 0.1,
              },
              mean_confidence: null,
              drift_suspected: true,
            },
          ],
        },
      });
    return r.fulfill({ json: { items: [], next_cursor: null } });
  });
  await page.route("**/api/v1/nodes**", async (r) => {
    const req = r.request();
    if (req.url().includes("/config")) {
      if (req.method() === "PUT") {
        e.configs.push(req.postDataJSON());
        if (e.sinEsquema)
          return r.fulfill({ status: 409, json: { title: "x", status: 409, code: "agent_params_schema_unavailable" } });
        if (e.rechazarConfig)
          return r.fulfill({
            status: 422,
            json: { title: "x", status: 422, errors: [{ pointer: "/vision/every_s", detail: "Debe ser al menos 5" }] },
          });
      }
      return r.fulfill({
        json: { desired: { vision: { enabled: true, every_s: 60 } }, reported: null, in_sync: false },
      });
    }
    return r.fulfill({
      json: {
        items: [
          {
            node_id: NODO,
            display_name: "Cámara norte",
            hardware_model: "rpi5",
            has_camera: true,
            status: "active",
            space_id: ESPACIO_ID,
            online: true,
          },
        ],
        next_cursor: null,
      },
    });
  });
}

const estado = (): Estado => ({
  pedidos: [],
  zonas: [],
  configs: [],
  campanas: [],
  limite429: false,
  rechazarConfig: false,
});

async function revisar(page: Page) {
  await page.evaluate(() =>
    Promise.all(
      document
        .getAnimations()
        .filter((a) => a.effect?.getTiming().iterations !== Infinity)
        .map((a) => a.finished.catch(() => undefined)),
    ),
  );
  const axe = await new AxeBuilder({ page }).withTags(["wcag2a", "wcag2aa", "wcag21aa", "wcag22aa"]).analyze();
  expect(axe.violations.filter((v) => v.impact === "serious" || v.impact === "critical").map((v) => v.id)).toEqual([]);
  const m = await page.evaluate(() => ({
    h: document.documentElement.scrollWidth - window.innerWidth,
    texto: document.body.innerText,
  }));
  expect(m.h).toBeLessThanOrEqual(0);
  expect(m.texto).not.toMatch(/[0-9a-f]{8}-[0-9a-f]{4}-|simulad|sintétic/i);
}

test("/ops/detection: el operador ve la imagen 60 s sin descarga, sin zonas, y la cuota se agota con aviso claro", async ({
  page,
}) => {
  await page.setViewportSize({ width: 1366, height: 768 });
  const e = estado();
  await conDeteccion(page, "operator", e);
  await page.goto("/ops/detection");
  await expect(page.getByRole("tab", { name: d("detection.tabs.zones") })).toHaveCount(0);
  await expect(page.getByText(d("detection.quota.left", { left: 6, limit: 6 }))).toBeVisible();
  await page.getByRole("button", { name: d("detection.view.request") }).click();
  const img = page.getByRole("img", { name: /Imagen con personas ocultas de/ });
  await expect(img).toBeVisible();
  expect(await img.getAttribute("src")).toMatch(/^blob:/);
  expect(e.pedidos[0]).toMatchObject({ purpose: "view", reason: "verify_occupancy" });
  await expect(page.getByText(d("detection.quota.left", { left: 5, limit: 6 }))).toBeVisible();
  await expect(page.getByRole("link", { name: /descargar/i })).toHaveCount(0);
  await revisar(page);
  await page.getByRole("button", { name: d("detection.view.close") }).click();
  await expect(img).toHaveCount(0);
  e.limite429 = true;
  await page.getByRole("button", { name: d("detection.view.request") }).click();
  await expect(page.getByText(d("detection.err.quota", { min: 10 }))).toBeVisible();
});

test("/ops/detection: el administrador publica una zona, ve el error del servidor en su campo y crea una campaña", async ({
  page,
}) => {
  await page.setViewportSize({ width: 1366, height: 768 });
  const e = estado();
  await conDeteccion(page, "admin", e);
  await page.goto("/ops/detection?tab=zones");
  const lienzo = page.getByRole("group", { name: /Lienzo de la zona/ });
  await lienzo.click({ position: { x: 20, y: 20 } });
  await lienzo.click({ position: { x: 120, y: 20 } });
  await page.getByRole("button", { name: d("detection.zones.publish", { n: 1 }) }).click();
  await expect(page.getByText(d("detection.poly.min"))).toBeVisible();
  await lienzo.click({ position: { x: 120, y: 100 } });
  await page.getByRole("button", { name: d("detection.zones.publish", { n: 1 }) }).click();
  await expect(page.getByText(d("detection.zones.published", { n: 1 }))).toBeVisible();
  await revisar(page);

  await page.getByRole("tab", { name: d("detection.tabs.params") }).click();
  e.rechazarConfig = true;
  await page.getByLabel(d("detection.field.every")).fill("1");
  await expect(page.getByText(d("detection.params.range", { min: 5, max: 900 })).first()).toBeVisible();
  await page.getByLabel(d("detection.field.every")).fill("6");
  await page.getByRole("button", { name: d("detection.params.save") }).click();
  await expect(page.getByText("Debe ser al menos 5")).toBeVisible();

  await page.getByRole("tab", { name: d("detection.tabs.validation") }).click();
  await expect(page.getByText(d("detection.val.empty"))).toBeVisible();
  await page.getByRole("button", { name: d("detection.val.new") }).click();
  await page.getByLabel(d("detection.val.name")).fill("Tarde de sábado");
  const manana = new Date(Date.now() + 86_400_000).toISOString().slice(0, 16);
  await page.getByLabel(d("detection.val.start")).fill(manana);
  await page.getByRole("button", { name: d("detection.val.create") }).click();
  await expect(page.getByText(d("detection.val.coverage", { a: 2, b: 3 })).first()).toBeVisible();
  await revisar(page);

  await page.getByRole("tab", { name: d("detection.tabs.quality") }).click();
  await expect(page.getByText(d("detection.noData")).first()).toBeVisible();
  await expect(page.getByText(d("detection.q.drift")).first()).toBeVisible();
  await page.setViewportSize({ width: 390, height: 800 });
  await revisar(page);
});

test("/ops/detection: los 409 sin zonas publicadas y sin parámetros del programa se explican sin perder lo escrito", async ({
  page,
}) => {
  await page.setViewportSize({ width: 1366, height: 768 });
  const e = { ...estado(), sinZonas: true, sinEsquema: true };
  await conDeteccion(page, "admin", e);
  await page.goto("/ops/detection?tab=params");
  await page.getByLabel(d("detection.field.every")).fill("90");
  await page.getByRole("button", { name: d("detection.params.save") }).click();
  await expect(page.getByText(d("detection.err.paramsUnavailable"))).toBeVisible();
  await expect(page.getByLabel(d("detection.field.every"))).toHaveValue("90");
  await revisar(page);

  await page.getByRole("tab", { name: d("detection.tabs.validation") }).click();
  await page.getByRole("button", { name: d("detection.val.new") }).click();
  await page.getByLabel(d("detection.val.name")).fill("Tarde de sábado");
  const manana = new Date(Date.now() + 86_400_000).toISOString().slice(0, 16);
  await page.getByLabel(d("detection.val.start")).fill(manana);
  await page.getByRole("button", { name: d("detection.val.create") }).click();
  await expect(page.getByText(d("detection.err.zonesNotPublished"))).toBeVisible();
  await expect(page.getByLabel(d("detection.val.name"))).toHaveValue("Tarde de sábado");
  await revisar(page);
});

test("/ops/detection: las pestañas se recorren con las flechas del teclado", async ({ page }) => {
  await conDeteccion(page, "admin", estado());
  await page.goto("/ops/detection");
  await page.getByRole("tab", { name: d("detection.tabs.view") }).focus();
  await page.keyboard.press("ArrowRight");
  await expect(page.getByRole("tab", { name: d("detection.tabs.zones") })).toBeFocused();
  await expect(page).toHaveURL(/tab=zones/);
});
