// FE-101 · CP-18 · RF-29 · Constitución 10 (SPEC-006 R28, R35; SPEC-009 por escribir) · Consola /ops/devices: telemetría y rol.
// Intención: el admin ve la lista con su nodo emulado rotulado «Nodo emulado» y, en la ficha, la temperatura del SoC graficada a 24 h
// y a 30 d con los huecos como hueco (nunca 0, INV-03); el operator ve los mismos nodos sin ese rótulo. En ningún rol aparece un
// identificador (node_id) y el nodo sin nombre legible se rotula «Nodo de <espacio>».
// Escenario protegido. Ejecución:
//   node --experimental-strip-types --test tools/acceptance/frontend/FE-101_consola-nodo-emulado.spec.ts
import { test } from "node:test";
import assert from "node:assert/strict";
import { correrSonda } from "./FE-55_consola-support.spec.ts";

const SONDA = String.raw`
import { expect, test } from "@playwright/test";
import { instalar, UUID_A, UUID_B, SPACE_PROPIO } from "./fake-api";
test.use({ viewport: { width: 1366, height: 800 } });

const nodos = [
  { node_id: UUID_A, display_name: "Cancha Norte 1", space_id: SPACE_PROPIO, is_emulated: true },
  { node_id: UUID_B, display_name: null, space_id: SPACE_PROPIO, is_emulated: false },      // sin alias: rótulo derivado
];

test("FE-101 · admin: lista con nodo emulado, 0 identificadores, 30 d graficados con hueco", async ({ page }) => {
  const api = await instalar(page, { role: "admin", visible: nodos });
  await page.goto("/ops/devices");
  await expect(page.getByTestId("node-row")).toHaveCount(2);
  await expect(page.getByTestId("node-row").first()).toContainText("Cancha Norte 1");
  await expect(page.getByText("Nodo emulado")).toHaveCount(1);                       // solo el nodo emulado, solo el admin
  await expect(page.getByTestId("node-row").nth(1)).toContainText(/^.*Nodo de /s);    // rótulo sin alias
  expect(await page.evaluate(() => document.body.innerText)).not.toMatch(/[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-/i);

  await page.goto("/ops/devices/" + UUID_A);
  await page.getByRole("tab", { name: /rendimiento/i }).click();                   // rótulo vigente de la pestaña (CAMBIO-013)
  await expect(page.getByTestId("chart-soc_temp_c")).toBeVisible();                  // 24 h por defecto
  const de30d = page.waitForRequest((r) => { const u = new URL(r.url()); const sp = Date.parse(u.searchParams.get("to") ?? "") - Date.parse(u.searchParams.get("from") ?? ""); return u.pathname.endsWith("/heartbeats/series") && u.searchParams.get("metric") === "soc_temp_c" && sp >= 29 * 86400000 && sp <= 31 * 86400000; }, { timeout: 15000 });
  await page.getByRole("button", { name: /30\s*d/i }).click();
  await de30d;
  await expect(page.getByTestId("chart-soc_temp_c")).toHaveAttribute("data-gaps", /^[1-9]/);   // el punto con n = 0 es hueco
  const pedidas = api.calls.filter((c) => c.path.endsWith("/heartbeats/series") && c.query.get("metric") === "soc_temp_c");
  const span = (c: any) => Date.parse(c.query.get("to")) - Date.parse(c.query.get("from"));
  expect(pedidas.some((c) => span(c) >= 29 * 86400000 && span(c) <= 31 * 86400000)).toBe(true);
  expect(await page.evaluate(() => document.body.innerText)).not.toMatch(/soc_temp_c|[0-9a-f]{8}-[0-9a-f]{4}-/i);
});

test("FE-101 · operator: mismos nodos, sin «Nodo emulado»", async ({ page }) => {
  await instalar(page, { role: "operator", visible: nodos });          // el núcleo no envía is_emulated al operator (R35)
  await page.goto("/ops/devices");
  await expect(page.getByTestId("node-row")).toHaveCount(2);
  await expect(page.getByText(/emulad/i)).toHaveCount(0);
  await page.goto("/ops/devices/" + UUID_A);
  await expect(page.getByText(/emulad/i)).toHaveCount(0);
});
`;

test("FE-101 · CP-18 · la consola grafica 30 d con hueco y rotula «Nodo emulado» solo al administrador (API simulada)", () => {
  const r = correrSonda("fe101-emulado", SONDA);
  assert.equal(r.status, 0, `la sonda de telemetría y rol falló:\n${r.cola}`);
});
