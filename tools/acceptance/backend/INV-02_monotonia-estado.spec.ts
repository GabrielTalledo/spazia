// INV-02 · Estado actual monótono con desempate determinista (SPEC-006 R12, R19; X-04; data-model §3.3 space_state; DLT-023).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención: space_state guarda el valor del minuto más reciente aunque los mensajes lleguen desordenados; un mensaje repetido
// o una segunda versión no marcada del mismo minuto no lo tocan (ni su updated_at); con el mismo minuto, la fila correcta
// sustituye a la marcada ts_skewed y nunca al revés, de modo que dos órdenes de llegada distintos dejan el mismo estado.
// Ejecución: node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/backend/INV-02_monotonia-estado.spec.ts
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import {
  createQueues, startCore, seedSite, send, waitFor, readingsMsg, stat, minuteFloor, sleep, scalar, count, uuidv7, actor, api,
  ALWAYS_OPEN, type Queues, type Core, type Site,
} from "./SPEC-006_ingest-support.spec.ts";

let q: Queues, core: Core;
before(async () => { q = await createQueues(); core = await startCore(q.url); });
after(() => core?.stop());

const VAR = "(SELECT variable_id FROM variable_catalog WHERE code='temperature')";
const state = (s: Site) => scalar(`SELECT round(value::numeric,1)||'|'||extract(epoch FROM ts)::bigint FROM space_state WHERE space_id='${s.spaceId}' AND variable_id=${VAR}`);
const updatedAt = (s: Site) => scalar(`SELECT updated_at FROM space_state WHERE space_id='${s.spaceId}' AND variable_id=${VAR}`);
const rows = (s: Site) => count(`SELECT count(*) FROM reading_minute WHERE space_id='${s.spaceId}'`);
const skewedRows = (s: Site) => count(`SELECT count(*) FROM reading_minute WHERE space_id='${s.spaceId}' AND ts_skewed`);

/** Envía uno y espera a que el consumidor lo procese (efecto visible o cola de un mensaje drenada). */
async function one(s: Site, msg: unknown, settled: () => boolean) {
  await send(q.url, [msg]);
  await waitFor("mensaje procesado", () => settled(), (v) => v, 60_000, 500);
}
const msg = (s: Site, tsMs: number, value: number, o: { msgId?: string; skewed?: boolean } = {}) => {
  const rec = Date.now();
  return readingsMsg({ nodeId: s.nodeId, receivedAtMs: rec }, { msgId: o.msgId, sentAtMs: o.skewed ? rec - 600000 : rec, minutes: [[tsMs, stat(value, 6)]] });
};

test("INV-02 · X-04 · desordenados: el minuto más reciente gana; un repetido o una segunda versión del minuto no cambian el estado ni updated_at", async () => {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  // Alineación de tiempo: /current anula valores de más de 2 periodos (120 s); se arranca al inicio del minuto y se usan los dos minutos cerrados más recientes.
  while (Date.now() % 60000 > 20000) await sleep(1000);
  const base = minuteFloor(Date.now());
  const t1 = base - 120000, t2 = base - 60000;
  const m2 = msg(s, t2, 22.0);
  await one(s, m2, () => rows(s) === 1);
  await one(s, msg(s, t1, 21.0), () => rows(s) === 2);
  assert.equal(state(s), `22.0|${t2 / 1000}`, "el minuto anterior que llega tarde no retrocede el estado");
  const u = updatedAt(s);
  await sleep(1500);
  await send(q.url, [m2, msg(s, t2, 99.0)]);                // el mismo mensaje y otra versión no marcada del mismo minuto
  await sleep(4000);
  assert.equal(rows(s), 2);
  assert.equal(state(s), `22.0|${t2 / 1000}`, "un duplicado no cambia el valor");
  assert.equal(updatedAt(s), u, "un duplicado no cambia updated_at");
  const who = actor("operator", [s.spaceId]);
  const cur = await api(core, "GET", `/api/v1/spaces/${s.spaceId}/current`, who);
  const v = cur.body?.variables?.find((x: any) => x.code === "temperature");
  assert.ok(v && Math.abs(v.value - 22.0) < 0.05 && Date.parse(v.ts) === t2, "/current muestra el minuto más reciente");
});

test("INV-02 · X-04/DLT-023 · empate en el mismo minuto: dos órdenes de llegada (marcada→correcta y correcta→marcada) dejan el mismo estado", async () => {
  const a = seedSite({ status: "active", openingHours: ALWAYS_OPEN }), b = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const t = minuteFloor(Date.now()) - 60000;
  // Corrida 1: llega primero la marcada (30.0) y luego la correcta (31.0): la correcta la sustituye y el estado se actualiza.
  await one(a, msg(a, t, 30.0, { skewed: true, msgId: uuidv7() }), () => skewedRows(a) === 1);
  assert.equal(state(a), `30.0|${t / 1000}`);
  await one(a, msg(a, t, 31.0), () => skewedRows(a) === 0 && rows(a) === 1);
  // Corrida 2: llega primero la correcta y luego la marcada: la marcada es duplicado y no toca nada.
  await one(b, msg(b, t, 31.0), () => rows(b) === 1);
  const ub = updatedAt(b);
  await send(q.url, [msg(b, t, 30.0, { skewed: true })]);
  await sleep(4000);
  assert.equal(skewedRows(b), 0, "la marcada no sustituye a la correcta");
  assert.equal(updatedAt(b), ub, "la marcada que llega después no cambia updated_at");
  assert.equal(state(a), `31.0|${t / 1000}`, "corrida 1 termina con la lectura correcta");
  assert.equal(state(b), state(a), "ambas corridas terminan en el mismo estado");
});
