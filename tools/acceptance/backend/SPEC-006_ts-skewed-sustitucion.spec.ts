// SPEC-006 · Regla de reloj y sustitución de filas desfasadas (R12, R13; DLT-023; X-01; 03 D-05 L579).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención: |sent_at − received_at| > 120 s o algún ts > received_at + 120 s marca la fila; la marcada nunca desplaza a la correcta
// y la correcta sí la reemplaza. Los tiempos van en el mensaje (received_at lo da la regla), sin depender del reloj del equipo.
// Ejecución: node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/backend/SPEC-006_ts-skewed-sustitucion.spec.ts
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { createQueues, startCore, seedSite, send, waitFor, queueTotal, readingsMsg, stat, minuteFloor, scalar, type Queues, type Core, type Site } from "./SPEC-006_ingest-support.spec.ts";

let q: Queues, core: Core;
before(async () => { q = await createQueues(); core = await startCore(q.url); });
after(() => core?.stop());

const row = (s: Site, ts: number) =>
  scalar(`SELECT ts_skewed::text || '|' || round(mean::numeric, 1)::text FROM reading_minute WHERE space_id='${s.spaceId}' AND ts = to_timestamp(${ts / 1000})`);
const settle = (s: Site, ts: number) => waitFor("fila guardada", () => row(s, ts), (v) => v.includes("|"), 120_000);

test("SPEC-006 · R13/X-01 · 119 s y 120 s exactos no marcan; 121 s sí, en ambos sentidos y por ts futuro", async () => {
  const s = seedSite();
  const r = minuteFloor(Date.now()) - 3600000;                    // received_at en un límite de minuto, hace 1 h
  const base = r - 10 * 60000;
  // Cada mensaje lleva su propio received_at, espaciado 1 s (≤ 4 msg/s por nodo); sent_at y ts se miden contra el suyo.
  const at = (i: number) => r + i * 1000;
  // Los dos últimos casos miden ts contra received_at y ts debe caer en minuto exacto: su received_at va en un límite de minuto
  // distinto de r (r - 5 min y r - 3 min), no espaciado 1 s.
  const recv5 = r - 300000, recv6 = r - 180000;
  const cases: [string, number, number, string, number][] = [   // [caso, ts, sent_at, ts_skewed esperado, received_at]
    ["sent_at -119 s", base + 0 * 60000, at(0) - 119000, "false", at(0)],
    ["sent_at -120 s", base + 1 * 60000, at(1) - 120000, "false", at(1)],
    ["sent_at -121 s", base + 2 * 60000, at(2) - 121000, "true", at(2)],
    ["sent_at +119 s", base + 3 * 60000, at(3) + 119000, "false", at(3)],
    ["sent_at +121 s", base + 4 * 60000, at(4) + 121000, "true", at(4)],
    ["ts = received_at + 120 s", recv5 + 120000, recv5, "false", recv5],
    ["ts = received_at + 180 s", recv6 + 180000, recv6, "true", recv6],
  ];
  await send(q.url, cases.map(([, ts, sent, , rec], i) => readingsMsg({ nodeId: s.nodeId, receivedAtMs: rec }, { sentAtMs: sent, minutes: [[ts, stat(20 + i)]] })));
  for (const [name, ts, , want] of cases) {
    const got = (await settle(s, ts)).split("|")[0];
    assert.equal(got, want, `${name}: ts_skewed`);
  }
});

test("SPEC-006 · R12/R13 · la fila corregida reemplaza a la marcada, y la marcada no reemplaza a la corregida", async () => {
  const s = seedSite();
  const r = minuteFloor(Date.now()) - 1800000;
  const rule = (k: number) => ({ nodeId: s.nodeId, receivedAtMs: r + k * 1000 });   // received_at espaciado 1 s por mensaje
  const tsA = r - 5 * 60000, tsB = tsA + 60000;
  // A: llega primero la marcada (media 10) y después la correcta (media 20) -> queda la correcta.
  await send(q.url, [readingsMsg(rule(0), { sentAtMs: r + 200000, minutes: [[tsA, stat(10)]] })]);
  assert.equal(await settle(s, tsA), "true|10.0");
  await send(q.url, [readingsMsg(rule(1), { sentAtMs: r + 1000, minutes: [[tsA, stat(20)]] })]);
  await waitFor("reemplazo por la correcta", () => row(s, tsA), (v) => v === "false|20.0", 120_000);
  // B: llega primero la correcta (30) y después la marcada (99) -> queda la correcta.
  await send(q.url, [readingsMsg(rule(2), { sentAtMs: r + 2000, minutes: [[tsB, stat(30)]] })]);
  assert.equal(await settle(s, tsB), "false|30.0");
  await send(q.url, [readingsMsg(rule(3), { sentAtMs: r + 3000 + 200000, minutes: [[tsB, stat(99)]] })]);
  await waitFor("cola vacía", () => queueTotal(q.url), (n) => n === 0, 120_000);
  assert.equal(row(s, tsB), "false|30.0", "la fila marcada no desplaza a la correcta");
  // Una nueva entrega idéntica de la correcta A no cambia nada.
  await send(q.url, [readingsMsg(rule(4), { sentAtMs: r + 4000, minutes: [[tsA, stat(20)]] })]);
  await waitFor("cola vacía", () => queueTotal(q.url), (n) => n === 0, 120_000);
  assert.equal(row(s, tsA), "false|20.0");
});

test("SPEC-006 · R12/INV-18 · tras reemplazar, hora y día reflejan el valor corregido y n no se duplica", async () => {
  const s = seedSite();
  const r = minuteFloor(Date.now()) - 7200000;
  const rule = (k: number) => ({ nodeId: s.nodeId, receivedAtMs: r + k * 1000 });
  const ts = r - 20 * 60000;
  await send(q.url, [readingsMsg(rule(0), { sentAtMs: r + 300000, minutes: [[ts, stat(10, 4)]] })]);
  await settle(s, ts);
  await send(q.url, [readingsMsg(rule(1), { sentAtMs: r + 1000, minutes: [[ts, stat(30, 4)]] })]);
  await waitFor("reemplazo", () => row(s, ts), (v) => v === "false|30.0", 120_000);
  const hourSql = `SELECT round(mean::numeric,1)::text||'|'||n FROM reading_hour WHERE space_id='${s.spaceId}' AND hour = date_trunc('hour', to_timestamp(${ts / 1000}))`;
  assert.equal(await waitFor("hora recalculada", () => scalar(hourSql), (v) => v === "30.0|4", 120_000), "30.0|4");
  assert.equal(scalar(`SELECT n FROM reading_day WHERE space_id='${s.spaceId}' ORDER BY day DESC LIMIT 1`), "4", "reading_day.n");
});
