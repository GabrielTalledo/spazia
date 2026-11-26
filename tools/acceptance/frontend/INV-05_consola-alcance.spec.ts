// INV-05 · DLT-037 (SPEC-004 §2.9; SPEC-009 por escribir) · Consola /ops/devices: alcance del operator.
// Intención: la lista muestra solo lo que el servidor entrega (los nodos de sus espacios) y la ficha de un nodo ajeno se comporta
// como una ficha inexistente: mismo estado vacío que un identificador que no existe, sin nombre ni dato del nodo ajeno y sin
// distinguir «prohibido» de «no existe».
// Escenario protegido. Ejecución:
//   node --experimental-strip-types --test tools/acceptance/frontend/INV-05_consola-alcance.spec.ts
import { test } from "node:test";
import assert from "node:assert/strict";
import { correrSonda } from "./FE-55_consola-support.spec.ts";

const SONDA = String.raw`
import { expect, test } from "@playwright/test";
import { instalar, UUID_A, UUID_B, UUID_AJENO, SPACE_PROPIO } from "./fake-api";
test.use({ viewport: { width: 1366, height: 800 } });

const propios = [
  { node_id: UUID_A, display_name: "Cancha Norte 1", space_id: SPACE_PROPIO, is_emulated: false },
  { node_id: UUID_B, display_name: "Cancha Norte 2", space_id: SPACE_PROPIO, is_emulated: false },
];

test("INV-05 · la lista solo trae los nodos del operator", async ({ page }) => {
  await instalar(page, { role: "operator", visible: propios });
  await page.goto("/ops/devices");
  await expect(page.getByTestId("node-row")).toHaveCount(2);
  await expect(page.getByText("Cancha Sur")).toHaveCount(0);
});

test("INV-05 · ficha ajena = ficha inexistente (mismo estado, sin datos del ajeno)", async ({ page }) => {
  await instalar(page, { role: "operator", visible: propios });
  await page.goto("/ops/devices/" + UUID_AJENO);
  await expect(page.getByTestId("node-sheet-missing")).toBeVisible();
  const ajeno = await page.getByTestId("node-sheet-missing").innerText();
  await page.goto("/ops/devices/99999999-9999-4999-8999-999999999999");               // identificador que no existe en ningún lado
  await expect(page.getByTestId("node-sheet-missing")).toBeVisible();
  expect(await page.getByTestId("node-sheet-missing").innerText()).toBe(ajeno);
  const cuerpo = await page.evaluate(() => document.body.innerText);
  expect(cuerpo).not.toMatch(/Cancha Sur|prohibid|sin permiso|403|404|[0-9a-f]{8}-[0-9a-f]{4}-/i);
  await expect(page.getByTestId("node-config-form")).toHaveCount(0);
});
`;

test("INV-05 · la consola no muestra nodos ajenos y trata su ficha como inexistente (API simulada)", () => {
  const r = correrSonda("inv05-alcance", SONDA);
  assert.equal(r.status, 0, `la sonda de alcance del operador falló:\n${r.cola}`);
});
