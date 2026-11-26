// FE-55 · CP-15 · RF-04 (SPEC-006 R24; SPEC-009 por escribir) · Consola /ops/devices: configuración deseada frente a reportada.
// Intención: un operator abre la ficha de su nodo, ve la configuración con su estado, un valor fuera de node-config/2 se bloquea en
// el cliente sin llamar al servidor, un 422 del servidor se muestra junto al campo, y un cambio válido se publica con la versión
// vigente + 1 y la ficha pasa a «en sincronía» sola (reported = desired) sin recargar.
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad. Ejecución:
//   node --experimental-strip-types --test tools/acceptance/frontend/FE-55_consola-config-reportada.spec.ts
import { test } from "node:test";
import assert from "node:assert/strict";
import { correrSonda } from "./FE-55_consola-support.spec.ts";

const SONDA = String.raw`
import { expect, test } from "@playwright/test";
import { instalar, UUID_A, SPACE_PROPIO } from "./fake-api";
test.use({ viewport: { width: 1366, height: 800 } });

const nodo = { node_id: UUID_A, display_name: "Cancha Norte 1", space_id: SPACE_PROPIO, is_emulated: false };
async function abrirConfig(page: any) {
  await page.goto("/ops/devices/" + UUID_A);
  await page.getByRole("tab", { name: /configuraci/i }).click();
  await expect(page.getByTestId("node-config-form")).toBeVisible();
}

test("FE-55 · valor fuera de esquema: bloqueado en el cliente, 0 PUT", async ({ page }) => {
  const api = await instalar(page, { role: "operator", visible: [nodo] });
  await abrirConfig(page);
  const campo = page.getByTestId("config-field-publishing.every_s");
  await expect(campo).toHaveValue("60");
  await campo.fill("5");                                          // mínimo del esquema: 30
  await page.getByTestId("config-save").click();
  await expect(campo).toHaveAttribute("aria-invalid", "true");
  expect(api.puts()).toHaveLength(0);
});

test("FE-55 · 422 del servidor campo a campo, luego publicación con version + 1 y convergencia sin recargar", async ({ page }) => {
  const api = await instalar(page, { role: "operator", visible: [nodo], reject422_once: true, converge_ms: 3000 });
  await abrirConfig(page);
  const campo = page.getByTestId("config-field-publishing.every_s");
  await campo.fill("90");
  await page.getByTestId("config-save").click();
  await expect(page.getByText("Valor no admitido por el nodo")).toBeVisible();      // mensaje del servidor junto al campo
  await expect(campo).toHaveAttribute("aria-invalid", "true");
  await page.getByTestId("config-save").click();                                     // el mismo valor, ahora aceptado
  await expect.poll(() => api.puts().length).toBe(2);
  const ultimo = api.puts()[1].body;
  expect(ultimo.schema).toBe("node-config/2");
  expect(ultimo.version).toBe(4);                                                    // vigente 3 + 1
  expect(ultimo.publishing.every_s).toBe(90);
  const sync = page.getByTestId("config-sync");
  await expect(sync).toHaveAttribute("data-in-sync", "false");                       // diferencia visible hasta igualar
  await expect(sync).toHaveAttribute("data-in-sync", "true", { timeout: 25000 });    // la ficha relee sola (≤ 60 s)
});

test("FE-55 · Constitución 10: ningún identificador en la ficha", async ({ page }) => {
  await instalar(page, { role: "operator", visible: [nodo] });
  await abrirConfig(page);
  const texto = await page.evaluate(() => document.body.innerText);
  expect(texto).not.toMatch(/publishing\.|every_s|node-config|[0-9a-f]{8}-[0-9a-f]{4}-/i);
});
`;

test("FE-55 · CP-15 · RF-04 · la consola valida, publica y muestra reported = desired (API simulada)", () => {
  const r = correrSonda("fe55-config", SONDA);
  assert.equal(r.status, 0, `la sonda de la consola de configuración falló:\n${r.cola}`);
});
