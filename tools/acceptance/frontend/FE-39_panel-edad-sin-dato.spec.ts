// FE-39 · INV-03 · RNF-01 (vista) · Panel: condición con su edad; con el nodo cortado, «Sin dato» con la edad del último dato, nunca 0.
// Escenario protegido (LOTE-F1-09). Ejecución: node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/frontend/FE-39_panel-edad-sin-dato.spec.ts
import { test } from "node:test";
import assert from "node:assert/strict";
import { defaultMock, minute, SPACE_A, withPanel, bodyText } from "./SPEC-008_panel-support.spec.ts";

test("FE-39 · user ve la temperatura con su edad y el UV como orientativo", async () => {
  await withPanel("user", defaultMock(), async (page, base) => {
    await page.goto(`${base}/panel?space=${SPACE_A.slug}`);
    await page.getByText(/23[.,]4/).first().waitFor({ timeout: 15000 });
    const txt = await bodyText(page);
    assert.match(txt, /hace 2 min/i, "falta la edad del dato («hace 2 min»)");
    assert.match(txt, /orientativ/i, "el UV debe llevar la palabra «orientativa»");
    assert.doesNotMatch(txt, /sin dato/i, "con datos vigentes no debe aparecer «Sin dato»");
  });
});

test("FE-39 · INV-03 · con el nodo cortado la celda dice «Sin dato», con borde discontinuo y la edad, nunca 0", async () => {
  const mock = defaultMock();
  await withPanel("user", mock, async (page, base) => {
    await page.goto(`${base}/panel?space=${SPACE_A.slug}`);
    await page.getByText(/23[.,]4/).first().waitFor({ timeout: 15000 });
    mock.current = { ...mock.current, version: 11, node_online: false, variables: [
      { code: "temperature", value: null, category: null, ts: minute(900_000), stale: true, age_s: 900 },
      { code: "uv_index", value: null, category: null, ts: minute(900_000), stale: true, age_s: 900 },
    ] };
    await page.reload();
    await page.getByText(/sin dato/i).first().waitFor({ timeout: 15000 });
    const txt = await bodyText(page);
    assert.match(txt, /hace 15 min/i, "«Sin dato» debe mostrar la edad del último dato");
    assert.doesNotMatch(txt, /(^|\s)0(?:[.,]0+)?\s*°\s?C/, "una temperatura nula se dibujó como 0");
    assert.doesNotMatch(txt, /23[.,]4/, "no debe mostrarse como vigente el valor anterior");
    const dashed = await page.evaluate(() => {
      const els = [...document.querySelectorAll("body *")].filter((e) => /sin dato/i.test(e.textContent ?? "") && e.children.length === 0);
      return els.some((e) => { for (let n: Element | null = e, i = 0; n && i < 5; n = n.parentElement, i++) if (getComputedStyle(n).borderStyle.includes("dashed")) return true; return false; });
    });
    assert.ok(dashed, "ninguna celda «Sin dato» tiene borde discontinuo");
  });
});
