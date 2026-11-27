// Corrección de los hallazgos IUI-F1-10, 11, 12, 14, 21, 22 y 23: un solo desplazamiento a 390 px, lista compacta legible,
// chip de sincronía, gravedad de los eventos y zona horaria legible. La API se simula en el borde de la red.
import AxeBuilder from "@axe-core/playwright";
import { expect, test, type Page } from "@playwright/test";
import { registerMessages, t } from "../src/i18n";
import { devicesMessages } from "../src/i18n/devices";
import { ESPACIO_ID, conSesion } from "./apoyo";

registerMessages(devicesMessages);
const NODO = "00000000-0000-4000-8000-0000000000b1";
const OTRO = "00000000-0000-4000-8000-0000000000b2";
const NOMBRE_LARGO = "Nodo de la entrada principal norte";

const nodo = (id: string) => ({
  node_id: id,
  hardware_model: "rpi5",
  has_camera: true,
  is_emulated: true,
  status: "active",
  space_id: ESPACIO_ID,
  online: true,
  agent_version: "1.4.2",
  config_version: 3,
  config_sync: "pending",
  last_seen_at: new Date(Date.now() - 40_000).toISOString(),
  display_name: id === NODO ? NOMBRE_LARGO : "Nodo de la cancha sur con nombre largo",
  queue_depth: 4,
  quarantine_state: null,
});
const doc = {
  schema: "node-config/2",
  version: 3,
  publishing: { every_s: 60, idle_every_s: 300, on_change: true, heartbeat_every_s: 300 },
  sampling: { read_every_s: 10 },
  schedule: { active: "07:00-22:00", tz: "America/Lima" },
};

async function simular(page: Page) {
  await conSesion(page, "admin");
  await page.route("**/api/v1/stream", (r) =>
    r.fulfill({ status: 200, contentType: "text/event-stream", body: "retry: 3600000\n\n" }),
  );
  await page.route("**/api/v1/spaces**", (r) =>
    r.fulfill({
      json: {
        items: [{ space_id: ESPACIO_ID, name: "Cancha Norte", slug: "cancha-norte", kind: "court", status: "active" }],
        next_cursor: null,
      },
    }),
  );
  await page.route("**/api/v1/nodes**", (r) => {
    const url = new URL(r.request().url());
    const [, id, ...resto] = url.pathname.replace("/api/v1/nodes", "").split("/");
    const sub = resto.join("/");
    if (!id) return r.fulfill({ json: { items: [nodo(NODO), nodo(OTRO)], next_cursor: null } });
    if (!sub) return r.fulfill({ json: nodo(id) });
    if (sub === "config")
      return r.fulfill({ json: { desired: { ...doc, publishing: { every_s: 120 } }, reported: doc, in_sync: false } });
    if (sub === "heartbeats/series") {
      const p = url.searchParams;
      const desde = Date.parse(p.get("from") ?? "");
      const hasta = Date.parse(p.get("to") ?? "");
      const points = [];
      for (let ts = desde; ts < hasta; ts += 300_000)
        points.push({ ts: new Date(ts).toISOString(), mean: 72, min: 70, max: 75, n: 5 });
      return r.fulfill({
        json: { metric: p.get("metric"), bucket_s: 300, from: p.get("from"), to: p.get("to"), points },
      });
    }
    if (sub === "events") {
      const ahora = new Date().toISOString();
      const ev = (kind: string) => ({ message_type: "event", kind, sent_at: ahora, received_at: ahora });
      return r.fulfill({
        json: { items: [ev("service_restarted"), ev("sensor_fault"), ev("queue_high")], next_cursor: null },
      });
    }
    return r.fulfill({ json: { items: [], next_cursor: null } });
  });
}

const sinDesbordes = (page: Page) =>
  page.evaluate(() => document.documentElement.scrollWidth - document.documentElement.clientWidth);

test("390 px: Configuración desplaza un solo contenedor y el documento no desplaza", async ({ page }) => {
  await page.setViewportSize({ width: 390, height: 800 });
  await simular(page);
  await page.goto(`/ops/devices/${NODO}`);
  await expect(page.getByTestId("node-config-form")).toBeVisible();
  const medidas = await page.evaluate(() => {
    const desplaza = (el: Element) => {
      const o = getComputedStyle(el).overflowY;
      return (o === "auto" || o === "scroll") && el.scrollHeight > el.clientHeight + 1;
    };
    const anidados = [...document.querySelectorAll("*")].filter(desplaza).length;
    return { anidados, doc: document.documentElement.scrollHeight - document.documentElement.clientHeight };
  });
  expect(medidas.anidados).toBe(1);
  expect(medidas.doc).toBe(0);
  expect(await sinDesbordes(page)).toBe(0);
  await expect(page.getByRole("group", { name: t("devices.group.schedule") })).toBeVisible();
  const axe = await new AxeBuilder({ page }).withTags(["wcag2a", "wcag2aa", "wcag22aa"]).analyze();
  expect(axe.violations).toEqual([]);
});

for (const ancho of [1366, 1920] as const) {
  test(`${ancho} px: nombres legibles en la lista compacta, chip de sincronía y zona legible`, async ({ page }) => {
    await page.setViewportSize({ width: ancho, height: ancho === 1366 ? 768 : 1080 });
    await simular(page);
    await page.goto(`/ops/devices/${NODO}`);
    await expect(page.getByTestId("head-sync")).toContainText(t("devices.config.pendingBadge"));
    const fila = page.getByTestId("node-row").first();
    const enlace = fila.getByRole("link");
    await expect(enlace).toHaveAttribute("title", /Nodo de la/);
    const [visible, total] = await enlace.evaluate((a) => {
      const s = a.querySelector("span") as HTMLElement;
      return [s.clientWidth, s.scrollWidth];
    });
    expect(visible).toBeGreaterThan(150);
    expect(total - visible).toBeLessThan(120);
    const tz = page.getByTestId("config-field-schedule.tz");
    await expect(tz.locator("option:checked")).toHaveText(/^Lima \(UTC.5\)$/);
    await expect(page.getByText("America/Lima", { exact: false })).toHaveCount(0);
    expect(await sinDesbordes(page)).toBe(0);
    const axe = await new AxeBuilder({ page }).withTags(["wcag2a", "wcag2aa", "wcag22aa"]).analyze();
    expect(axe.violations).toEqual([]);
  });
}

test("Eventos con gravedad y Configuración muestra el valor por defecto en vez de «Sin dato»", async ({ page }) => {
  await page.setViewportSize({ width: 1366, height: 768 });
  await simular(page);
  await page.goto(`/ops/devices/${NODO}?tab=events`);
  const filas = page.getByRole("row");
  await expect(filas.filter({ hasText: t("devices.kind.service_restarted") })).toContainText(
    t("devices.severity.info"),
  );
  await expect(filas.filter({ hasText: t("devices.kind.sensor_fault") })).toContainText(t("devices.severity.critical"));
  await expect(filas.filter({ hasText: t("devices.kind.queue_high") })).toContainText(t("devices.severity.warn"));
  await page.goto(`/ops/devices/${NODO}`);
  await expect(page.getByText(t("devices.config.noData"), { exact: true })).toHaveCount(0);
});

test("Telemetría: los rótulos de umbral se dibujan y no hay desborde ni violaciones", async ({ page }) => {
  await page.setViewportSize({ width: 1366, height: 768 });
  await simular(page);
  await page.goto(`/ops/devices/${NODO}?tab=telemetry`);
  const grafico = page.getByTestId("chart-soc_temp_c");
  await expect(grafico.locator("canvas").first()).toBeVisible();
  await grafico.screenshot({ path: process.env.CAPTURA_UMBRAL ?? "e2e/.resultados/umbral.png" });
  expect(await sinDesbordes(page)).toBe(0);
  const axe = await new AxeBuilder({ page }).withTags(["wcag2a", "wcag2aa", "wcag22aa"]).analyze();
  expect(axe.violations).toEqual([]);
});
