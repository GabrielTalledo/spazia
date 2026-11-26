// INV-05 · R7 · IUI-F0-03 · Una ruta no permitida se ve igual que una inexistente; el selector solo ofrece espacios del actor.
// Escenario protegido (LOTE-F1-09). Ejecución: node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/frontend/INV-05_ruta-no-permitida.spec.ts
import { test } from "node:test";
import assert from "node:assert/strict";
import { defaultMock, SPACE_A, SPACE_B, withPanel, bodyText } from "./SPEC-008_panel-support.spec.ts";

async function vista(page: any, url: string) {
  await page.goto(url);
  await page.waitForLoadState("networkidle");
  await page.waitForTimeout(800);
  const main = page.locator("main");
  const contenido = (await main.count()) ? await main.first().innerText() : await bodyText(page);
  return { contenido: contenido.trim(), titulo: await page.title() };
}

test("INV-05 · R7 · user en /ops/devices ve exactamente la vista de /nope", async () => {
  await withPanel("user", defaultMock(), async (page, base) => {
    const inexistente = await vista(page, `${base}/nope`);
    const noPermitida = await vista(page, `${base}/ops/devices`);
    assert.ok(inexistente.contenido.length > 0, "la vista «no encontrada» está vacía");
    assert.equal(noPermitida.contenido, inexistente.contenido, "la ruta no permitida revela algo distinto de una inexistente");
    assert.equal(noPermitida.titulo, inexistente.titulo, "el título del documento delata la ruta no permitida");
    assert.doesNotMatch(noPermitida.contenido, /permiso|acceso denegado|no autorizad|prohibid/i);
  });
});

test("INV-05 · el espacio de otro actor se trata como inexistente y no aparece en el selector", async () => {
  await withPanel("user", defaultMock(), async (page, base) => {
    await vista(page, `${base}/panel?space=${SPACE_A.slug}`);
    assert.match(await bodyText(page), /Cancha Norte/, "el selector o la cabecera debe mostrar el espacio propio");
    const ajeno = await vista(page, `${base}/panel?space=${SPACE_B.slug}`);
    const texto = await bodyText(page);
    const inexistente = await vista(page, `${base}/nope`);
    assert.doesNotMatch(texto, /Cancha Ajena/, "el nombre de un espacio ajeno apareció en la interfaz");
    assert.equal(ajeno.contenido, inexistente.contenido, "un espacio ajeno se distingue de uno inexistente");
  });
});
