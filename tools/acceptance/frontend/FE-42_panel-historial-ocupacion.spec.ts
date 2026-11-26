// FE-42 · FE-45 · RF-08 · RF-14 · X-19 · Panel: ocupación con nivel, rango y calidad; historial con rangos, granularidad rotulada y ventana alineada.
// Escenario protegido (LOTE-F1-09). Ejecución: node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/frontend/FE-42_panel-historial-ocupacion.spec.ts
import { test } from "node:test";
import assert from "node:assert/strict";
import { defaultMock, SPACE_A, withPanel, bodyText } from "./SPEC-008_panel-support.spec.ts";

const hours = (n: number, granMs = 3600_000) => Array.from({ length: n }, (_, i) => ({
  ts: new Date(Math.floor(Date.now() / granMs) * granMs - (n - i) * granMs).toISOString(),
  mean: i === 5 ? null : 20 + (i % 7), min: i === 5 ? null : 18, max: i === 5 ? null : 27, n: i === 5 ? 0 : 60,
}));

test("FE-45 · user ve el nivel de ocupación en palabras, el rango y la calidad del conteo", async () => {
  await withPanel("user", defaultMock(), async (page, base) => {
    await page.goto(`${base}/panel?space=${SPACE_A.slug}`);
    await page.getByText(/moderada/i).first().waitFor({ timeout: 15000 });
    const txt = await bodyText(page);
    assert.match(txt, /\b9\s*(?:–|-|a)\s*15\b/, "falta el rango de personas 9–15");
    assert.match(txt, /calidad/i, "falta la calidad del conteo");
  });
});

test("FE-45 · INV-03 · sin conteo la ocupación dice «Sin dato», no 0", async () => {
  const mock = defaultMock();
  mock.current = { ...mock.current, occupancy: { count: null, count_low: null, count_high: null, level: null, ts: null } };
  await withPanel("user", mock, async (page, base) => {
    await page.goto(`${base}/panel?space=${SPACE_A.slug}`);
    await page.getByText(/sin dato/i).first().waitFor({ timeout: 15000 });
    assert.doesNotMatch(await bodyText(page), /\b0\s+personas/i);
  });
});

test("FE-42 · RF-08 · X-19 · el historial ofrece los 5 rangos, rotula la granularidad y alinea la ventana a 5 min", async () => {
  const mock = defaultMock();
  mock.series = (q) => ({ variable: q.get("variable") ?? "temperature", granularity: "hour", unit: "°C", completeness: 0.96, next_cursor: null, points: hours(24) });
  mock.occupancySeries = () => ({ granularity: "hour", next_cursor: null, points: hours(24) });
  await withPanel("user", mock, async (page, base) => {
    await page.goto(`${base}/panel?space=${SPACE_A.slug}`);
    for (const r of ["1 h", "1 d", "7 d", "30 d", "1 año"]) {
      await page.getByText(r, { exact: true }).first().waitFor({ timeout: 15000 });
    }
    await page.getByText("7 d", { exact: true }).first().click();
    await page.waitForTimeout(1500);
    assert.match(await bodyText(page), /por hora|horari[oa]|cada hora/i, "la vista no rotula la granularidad que decidió el servidor");
    assert.ok(mock.seriesRequests.length > 0, "el historial no pidió /series");
    for (const q of mock.seriesRequests) {
      for (const k of ["from", "to"]) {
        const v = q.get(k);
        if (!v) continue;
        const d = new Date(v);
        assert.equal(d.getUTCMinutes() % 5 === 0 && d.getUTCSeconds() === 0, true, `${k}=${v} no está alineado a la rejilla de 5 min`);
      }
    }
    assert.ok((await page.locator("table").count()) > 0, "el gráfico no trae su tabla accesible");
  });
});

test("FE-42 · RF-08 · el hueco de la serie no se dibuja como 0 y la completitud es visible", async () => {
  const mock = defaultMock();
  mock.series = () => ({ variable: "temperature", granularity: "hour", unit: "°C", completeness: 0.96, next_cursor: null, points: hours(24) });
  await withPanel("user", mock, async (page, base) => {
    await page.goto(`${base}/panel?space=${SPACE_A.slug}`);
    await page.getByText("1 d", { exact: true }).first().waitFor({ timeout: 15000 });
    await page.getByText("1 d", { exact: true }).first().click();
    await page.waitForTimeout(1500);
    assert.match(await bodyText(page), /96\s*%/, "falta la completitud (96 %)");
    const zeros = await page.locator("table td, table th").evaluateAll((els: Element[]) => els.filter((e) => /^0(?:[.,]0+)?$/.test((e.textContent ?? "").trim())).length);
    // La tabla puede mostrar `n` = 0 del hueco; ninguna celda de valor debe ser 0.
    assert.ok(zeros <= 1, `la tabla muestra ${zeros} celdas en 0: el hueco se dibujó como valor`);
  });
});
