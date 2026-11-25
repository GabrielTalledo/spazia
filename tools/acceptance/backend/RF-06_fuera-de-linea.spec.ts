// RF-06 · Fuera de línea a los 660 s y vuelta en línea con el latido (SPEC-006 R26, R48; 03 D-05 L576, L585, L612).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención: un nodo sin mensajes ni latidos pasa a offline cuando transcurren más de 660 s desde last_seen_at (nunca antes y
// a más tardar ~40 s después, por el barrido de 30 s); un aviso de presencia «connected» no lo devuelve a online; un latido sí.
// GET del nodo lo refleja en «online». Un mensaje de lecturas también lo devuelve a online (R48: «primer mensaje»).
// Ejecución: node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/backend/RF-06_fuera-de-linea.spec.ts
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import {
  createQueues, startCore, seedSite, send, waitFor, sleep, run, scalar, actor, api, heartbeatMsg, presenceMsg, readingsMsg, stat, minuteFloor,
  type Queues, type Core,
} from "./SPEC-006_ingest-support.spec.ts";

let q: Queues, core: Core;
before(async () => { q = await createQueues(); core = await startCore(q.url); });
after(() => core?.stop());

test("RF-06 · R26/R48 · offline al superar 660 s, presence no lo revive, un latido sí", { timeout: 300_000 }, async () => {
  const s = seedSite({ status: "active" });
  const adm = actor("admin");
  const r = run(`UPDATE node SET last_seen_at = now() - interval '600 seconds', link_state = 'online' WHERE node_id='${s.nodeId}'`);
  assert.equal(r.status, 0, `preparación: ${r.err.split("\n")[0]}`);
  const link = () => scalar(`SELECT link_state||'|'||extract(epoch FROM now() - last_seen_at)::int FROM node WHERE node_id='${s.nodeId}'`);
  let seen = "";
  await waitFor("transición a offline", () => (seen = link()), (v) => {
    const [st, age] = v.split("|");
    if (st === "offline") return true;
    assert.ok(Number(age) <= 705, `sigue online con ${age} s sin mensajes`);
    return false;
  }, 150_000, 1000);
  const age = Number(seen.split("|")[1]);
  assert.ok(age > 660, `pasó a offline con ${age} s (debe ser > 660)`);
  const g1 = await api(core, "GET", `/api/v1/nodes/${s.nodeId}`, adm);
  assert.equal(g1.status, 200);
  assert.equal(g1.body.online, false);

  await send(q.url, [presenceMsg({ nodeId: s.nodeId, receivedAtMs: Date.now() }, "connected")]);
  await sleep(40_000);
  assert.ok(link().startsWith("offline"), "la presencia es indicio y no cambia el estado de enlace");

  await send(q.url, [heartbeatMsg({ nodeId: s.nodeId, receivedAtMs: Date.now() })]);
  await waitFor("vuelta a online", () => link(), (v) => v.startsWith("online"), 60_000, 500);
  assert.equal((await api(core, "GET", `/api/v1/nodes/${s.nodeId}`, adm)).body.online, true);
});

test("RF-06 · R48 · cualquier primer mensaje del nodo (no solo el latido) lo devuelve a online, con una sola transición", { timeout: 120_000 }, async () => {
  const s = seedSite({ status: "active" });
  const r = run(`UPDATE node SET last_seen_at = now() - interval '700 seconds', link_state = 'offline' WHERE node_id='${s.nodeId}'`);
  assert.equal(r.status, 0, `preparación: ${r.err.split(String.fromCharCode(10))[0]}`);
  const link = () => scalar(`SELECT coalesce(link_state,'-') FROM node WHERE node_id='${s.nodeId}'`);
  const now = Date.now();
  await send(q.url, [readingsMsg({ nodeId: s.nodeId, receivedAtMs: now }, { minutes: [[minuteFloor(now) - 60_000, stat(21)]] })]);
  await waitFor("vuelta a online con readings", () => link(), (v) => v === "online", 60_000, 500);
  await sleep(35_000);                       // un barrido completo: no vuelve a offline con last_seen_at reciente
  assert.equal(link(), "online");
});
