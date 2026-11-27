// CP-16 · INV-08 desde la consola: órdenes con vigencia por clase, reenvío manual acotado y vencidas (03 INV-08, D-07; SD-04;
// DLT-016, DLT-017, DLT-036, DLT-037; FE-55).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención: la vigencia depende de la clase (interactiva 60 s, mantenimiento 300 s); el reenvío desde la consola conserva el
// mismo command_id con intento creciente y, pasado el tope de 3 o vencida la orden, se rechaza (409); una orden vencida no
// revive con un acuse tardío; el operador ordena solo por la ruta de su espacio (la global es de administración: 403) y un nodo
// de otro espacio no existe para él (404).
// Presupuesto: ≤ 5 min.
// Ejecución: node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/backend/CP-16_ordenes-consola-reenvio.spec.ts
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import {
  createQueues, startCore, seedSite, send, waitFor, sleep, actor, api, startFakeIot, iotEnv, publishesOf, ackMsg, type Core, type Queues, type FakeIot,
} from "./SPEC-006_ingest-support.spec.ts";
import { f3Skip } from "./SPEC-002_f3-support.spec.ts";

const SKIP = await f3Skip();
let q: Queues, core: Core | undefined, iot: FakeIot | undefined;
before(async () => { if (SKIP) return; iot = await startFakeIot(); q = await createQueues(); core = await startCore(q.url, iotEnv(iot)); });
after(() => { core?.stop(); iot?.stop(); });

const order = (spaceId: string, nodeId: string, who: any, type: string, params: Record<string, unknown> = {}) =>
  api(core!, "POST", `/api/v1/spaces/${spaceId}/nodes/${nodeId}/commands`, who, { type, params });
const resend = (spaceId: string, nodeId: string, cid: string, who: any) =>
  api(core!, "POST", `/api/v1/spaces/${spaceId}/nodes/${nodeId}/commands/${cid}/resend`, who);

test("CP-16 · SD-04 · vigencia por clase: interactiva 60 s, mantenimiento 300 s", { skip: SKIP, timeout: 60_000 }, async () => {
  const s = seedSite({ status: "active" });
  const op = actor("operator", [s.spaceId]);
  const adm = actor("admin");
  const cases: [string, any, string, number][] = [
    ["clear_display", op, "interactive", 60], ["play_sound", op, "interactive", 60], ["sync_time", adm, "maintenance", 300], ["restart_service", adm, "maintenance", 300],
  ];
  for (const [type, who, klass, ttl] of cases) {
    const r = await order(s.spaceId, s.nodeId, who, type, type === "play_sound" ? { pattern: "info", repetitions: 1 } : {});
    assert.equal(r.status, 202, `${type} -> ${r.status} ${JSON.stringify(r.body)?.slice(0, 160)}`);
    assert.equal(r.body.class, klass, `${type} es ${klass}`);
    const span = (Date.parse(r.body.expires_at) - Date.parse(r.body.created_at)) / 1000;
    assert.ok(Math.abs(span - ttl) <= 2, `${type}: vigencia ${span} s frente a ${ttl} s`);
  }
});

test("CP-16 · INV-08 · reenvío manual: mismo command_id, intento creciente, tope de 3 y 409 al vencer", { skip: SKIP, timeout: 150_000 }, async () => {
  const s = seedSite({ status: "active" });
  const op = actor("operator", [s.spaceId]);
  const r = await order(s.spaceId, s.nodeId, op, "clear_display");
  assert.equal(r.status, 202);
  const cid = r.body.command_id;
  await waitFor("primera publicación", () => publishesOf(iot!, s.nodeId, cid).length, (n) => n >= 1, 15_000, 100);

  let accepted = 0, rejected = false;
  for (let i = 0; i < 5 && !rejected; i++) {
    const x = await resend(s.spaceId, s.nodeId, cid, op);
    if (x.status === 202) { accepted++; assert.equal(x.body.command_id, cid, "el reenvío conserva el command_id"); assert.ok(x.body.attempts <= 3); }
    else { assert.equal(x.status, 409, `tras el tope, conflicto (${x.status})`); rejected = true; }
    await sleep(500);
  }
  assert.ok(rejected, "el cuarto reenvío (o antes, si ya hubo reenvíos automáticos) se rechaza");
  assert.ok(accepted <= 3, `reenvíos aceptados: ${accepted}`);
  await sleep(2000);
  const pubs = publishesOf(iot!, s.nodeId, cid);
  assert.ok(pubs.length >= 1 + accepted && pubs.length <= 4, `publicaciones: ${pubs.length}`);
  const att = pubs.map((p) => p.payload.attempt);
  assert.ok(att.every((v, i) => i === 0 || v > att[i - 1]), `intento creciente (${att.join(",")})`);

  const other = await order(s.spaceId, s.nodeId, op, "clear_display");
  const cid2 = other.body.command_id;
  await waitFor("orden vencida", async () => (await api(core!, "GET", `/api/v1/nodes/${s.nodeId}/commands/${cid2}`, op)).body?.state, (v) => v === "expired", 120_000, 2000);
  assert.equal((await resend(s.spaceId, s.nodeId, cid2, op)).status, 409, "una orden vencida no se reenvía");
  await send(q.url, [ackMsg({ nodeId: s.nodeId, receivedAtMs: Date.now() }, cid2, "succeeded", { attempt: 1 })]);
  await sleep(5000);
  assert.equal((await api(core!, "GET", `/api/v1/nodes/${s.nodeId}/commands/${cid2}`, op)).body.state, "expired", "un acuse tardío no la revive");
});

test("CP-16 · DLT-037 · alcance: operador por la ruta global 403; nodo de otro espacio por su ruta 404", { skip: SKIP, timeout: 60_000 }, async () => {
  const a = seedSite({ status: "active" });
  const b = seedSite({ status: "active" });
  const op = actor("operator", [a.spaceId]);
  const both = actor("operator", [a.spaceId, b.spaceId]);
  assert.equal((await api(core!, "POST", `/api/v1/nodes/${a.nodeId}/commands`, op, { type: "clear_display", params: {} })).status, 403, "la ruta global es de administración");
  assert.equal((await order(a.spaceId, b.nodeId, op, "clear_display")).status, 404, "nodo de otro espacio bajo mi espacio");
  assert.equal((await order(b.spaceId, b.nodeId, op, "clear_display")).status, 403, "espacio fuera de mi alcance");
  const r = await order(b.spaceId, b.nodeId, both, "clear_display");
  assert.equal(r.status, 202);
  assert.equal((await resend(a.spaceId, b.nodeId, r.body.command_id, op)).status, 404, "reenvío cruzado entre espacios");
  assert.equal((await api(core!, "POST", `/api/v1/nodes/${b.nodeId}/commands/${r.body.command_id}/resend`, both)).status, 403, "reenvío global solo para administración");
});
