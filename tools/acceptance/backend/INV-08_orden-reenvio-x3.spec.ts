// INV-08 · Reenvío acotado de órdenes (SPEC-006 R25; 03 D-07 L918; DLT-016).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención: si no llega «received», la orden se reenvía como máximo 3 veces con el mismo command_id y attempt creciente, siempre
// antes de expires_at, y termina expired. Si el nodo acusa «received», no hay más reenvíos.
// Las esperas exactas (5, 15, 30 s) son [SUPUESTO] del contrato: se admiten de 2 a 4 publicaciones en total.
// Ejecución: node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/backend/INV-08_orden-reenvio-x3.spec.ts
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import {
  createQueues, startCore, seedSite, send, waitFor, sleep, actor, api, startFakeIot, iotEnv, publishesOf, ackMsg,
  type Queues, type Core, type FakeIot,
} from "./SPEC-006_ingest-support.spec.ts";

let q: Queues, core: Core, iot: FakeIot;
before(async () => { iot = await startFakeIot(); q = await createQueues(); core = await startCore(q.url, iotEnv(iot)); });
after(() => { core?.stop(); iot?.stop(); });

test("INV-08 · R25 · sin acuse: hasta 3 reenvíos con el mismo id dentro de la vigencia y luego expired", { timeout: 240_000 }, async () => {
  const s = seedSite({ status: "active" });
  const op = actor("operator", [s.spaceId]);
  const r = await api(core, "POST", `/api/v1/spaces/${s.spaceId}/nodes/${s.nodeId}/commands`, op, { type: "clear_display", params: {} });
  assert.equal(r.status, 202);
  const { command_id: cid, expires_at } = r.body;
  const get = async () => (await api(core, "GET", `/api/v1/nodes/${s.nodeId}/commands/${cid}`, op)).body;
  await waitFor("orden vencida", async () => (await get())?.state, (v) => v === "expired", 120_000, 2000);
  await sleep(10_000);
  const pubs = publishesOf(iot, s.nodeId, cid);
  assert.ok(pubs.length >= 2 && pubs.length <= 4, `publicaciones: ${pubs.length} (1 envío + hasta 3 reenvíos)`);
  const attempts = pubs.map((p) => p.payload.attempt);
  assert.deepEqual(attempts, attempts.map((_, i) => i + 1), `attempt creciente desde 1 (${attempts.join(",")})`);
  assert.ok(pubs.every((p) => p.at <= Date.parse(expires_at) + 1000), "ningún reenvío después de expires_at");
  const c = await get();
  assert.equal(c.state, "expired");
  assert.ok(c.attempts <= 3, `attempts = ${c.attempts}`);
});

test("INV-08 · R25 · con acuse received no se reenvía", { timeout: 120_000 }, async () => {
  const s = seedSite({ status: "active" });
  const op = actor("operator", [s.spaceId]);
  const r = await api(core, "POST", `/api/v1/spaces/${s.spaceId}/nodes/${s.nodeId}/commands`, op, { type: "clear_display", params: {} });
  assert.equal(r.status, 202);
  const cid = r.body.command_id;
  await waitFor("primera publicación", () => publishesOf(iot, s.nodeId, cid).length, (n) => n >= 1, 15_000, 100);
  await send(q.url, [ackMsg({ nodeId: s.nodeId, receivedAtMs: Date.now() }, cid, "received")]);
  await waitFor("estado received", async () => (await api(core, "GET", `/api/v1/nodes/${s.nodeId}/commands/${cid}`, op)).body?.state, (v) => v === "received", 30_000, 250);
  const n = publishesOf(iot, s.nodeId, cid).length;
  await sleep(35_000);
  assert.equal(publishesOf(iot, s.nodeId, cid).length, n, "sin reenvíos tras received");
});
