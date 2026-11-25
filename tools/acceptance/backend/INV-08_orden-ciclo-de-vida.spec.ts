// INV-08 · Ciclo de vida de una orden: vigencia por clase, estado monótono, final único y límite por usuario
// (SPEC-006 R25; CP-16; 03 D-07 L909–L918; DLT-016; DLT-028).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención: una orden interactiva vence a los 60 s y una de mantenimiento a los 300 s; se publica en el tópico del nodo con su
// command_id; los acuses received → executing → succeeded la llevan a succeeded y uno posterior no la retrocede; el flujo en vivo
// emite un evento command. Una orden sin acuse vence (expired) y un acuse tardío no la cambia pero queda en node_event.
// La 11.ª orden de un usuario en el mismo minuto recibe 429 con Retry-After; la 31.ª al mismo nodo también, sea quien sea.
// Ejecución: node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/backend/INV-08_orden-ciclo-de-vida.spec.ts
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import {
  createQueues, startCore, seedSite, send, waitFor, sleep, count, actor, api, openStream, startFakeIot, iotEnv, publishesOf, ackMsg,
  type Queues, type Core, type FakeIot, type Site, type Actor,
} from "./SPEC-006_ingest-support.spec.ts";

let q: Queues, core: Core, iot: FakeIot;
before(async () => { iot = await startFakeIot(); q = await createQueues(); core = await startCore(q.url, iotEnv(iot)); });
after(() => { core?.stop(); iot?.stop(); });

const order = (s: Site, who: Actor, type: string, params: unknown = {}) =>
  api(core, "POST", `/api/v1/spaces/${s.spaceId}/nodes/${s.nodeId}/commands`, who, { type, params });
const getCmd = async (s: Site, who: Actor, cid: string) => (await api(core, "GET", `/api/v1/nodes/${s.nodeId}/commands/${cid}`, who)).body;
const ack = (s: Site, cid: string, state: string) => send(q.url, [ackMsg({ nodeId: s.nodeId, receivedAtMs: Date.now() }, cid, state)]);
const DISPLAY = { text: "Cancha cerrada por mantenimiento", severity: "info", ttl_s: 30 };

test("INV-08 · R25/CP-16 · vigencia 60 s, publicación con su id, acuses hasta succeeded, sin retroceso y evento en vivo", { timeout: 180_000 }, async () => {
  const s = seedSite({ status: "active" });
  const op = actor("operator", [s.spaceId]);
  const stream = await openStream(core, op);
  try {
    const r = await order(s, op, "display_message", DISPLAY);
    assert.equal(r.status, 202, `orden válida -> ${r.status} ${JSON.stringify(r.body)?.slice(0, 200)}`);
    const c = r.body;
    assert.equal(c.class, "interactive");
    assert.equal(Date.parse(c.expires_at) - Date.parse(c.created_at), 60_000, "vigencia de una orden interactiva");
    const pubs = await waitFor("publicación de la orden", () => publishesOf(iot, s.nodeId, c.command_id), (p) => p.length >= 1, 15_000, 250);
    assert.equal(pubs[0].payload.type, "display_message");
    assert.equal(pubs[0].payload.attempt, 1);
    for (const st of ["received", "executing", "succeeded"]) {
      await ack(s, c.command_id, st);
      await waitFor(`estado ${st}`, async () => (await getCmd(s, op, c.command_id))?.state, (v) => v === st, 30_000, 500);
    }
    await ack(s, c.command_id, "received");
    await sleep(6000);
    assert.equal((await getCmd(s, op, c.command_id)).state, "succeeded", "un acuse posterior no retrocede el estado final");
    assert.ok(stream.events.some((e) => e.event === "command" && e.data?.command_id === c.command_id), "evento command en vivo");
  } finally { stream.close(); }

  const m = await order(s, op, "run_validation_capture", {});
  assert.equal(m.status, 202);
  assert.equal(m.body.class, "maintenance");
  assert.equal(Date.parse(m.body.expires_at) - Date.parse(m.body.created_at), 300_000, "vigencia de una orden de mantenimiento");
});

test("INV-08 · R25 · sin acuse la orden vence; un acuse tardío no la cambia y se guarda como evento del nodo", { timeout: 240_000 }, async () => {
  const s = seedSite({ status: "active" });
  const op = actor("operator", [s.spaceId]);
  const r = await order(s, op, "display_message", DISPLAY);
  assert.equal(r.status, 202);
  const cid = r.body.command_id;
  await waitFor("orden vencida", async () => (await getCmd(s, op, cid))?.state, (v) => v === "expired", 120_000, 2000);
  const exp = Date.now();
  assert.ok(exp - Date.parse(r.body.expires_at) < 30_000, "vence poco después de expires_at, no mucho más tarde");
  await ack(s, cid, "succeeded");
  await waitFor("acuse tardío registrado", () => count(`SELECT count(*) FROM node_event WHERE command_id='${cid}'`), (n) => n >= 1, 60_000, 500);
  assert.equal((await getCmd(s, op, cid)).state, "expired", "el estado final es único");
});

test("INV-08 · DLT-028 · la 11.ª orden de un usuario en el mismo minuto recibe 429 con Retry-After", { timeout: 120_000 }, async () => {
  const s = seedSite({ status: "active" });
  const op = actor("operator", [s.spaceId]);
  const codes: number[] = [];
  let last: Awaited<ReturnType<typeof order>> | undefined;
  for (let i = 0; i < 11; i++) { last = await order(s, op, "clear_display", {}); codes.push(last.status); }
  assert.deepEqual(codes.slice(0, 10), Array(10).fill(202), `las 10 primeras se aceptan (${codes.join(",")})`);
  assert.equal(codes[10], 429);
  assert.ok(Number(last!.headers.get("retry-after")) > 0, "Retry-After en segundos");
  assert.match(last!.headers.get("content-type") ?? "", /application\/problem\+json/);
});

test("INV-08 · DLT-028 · la orden 31 al mismo nodo en el minuto recibe 429 aunque la envíe otro usuario", { timeout: 180_000 }, async () => {
  const s = seedSite({ status: "active" });
  const ops = [1, 2, 3, 4].map(() => actor("operator", [s.spaceId]));
  const codes: number[] = [];
  for (const who of ops.slice(0, 3)) for (let i = 0; i < 10; i++) codes.push((await order(s, who, "clear_display", {})).status);
  assert.deepEqual(codes, Array(30).fill(202), `30 órdenes de 3 usuarios (10 c/u) se aceptan (${codes.join(",")})`);
  const over = await order(s, ops[3], "clear_display", {});
  assert.equal(over.status, 429, "la 31.ª al mismo nodo, de un usuario sin consumo propio");
  assert.ok(Number(over.headers.get("retry-after")) > 0, "Retry-After en segundos");
});
