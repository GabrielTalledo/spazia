// INV-02 · Acuses idempotentes y consulta paginada de eventos y latidos del nodo (SPEC-006 R28; FE-101; 03 D-06 L818; OC-02).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención: el mismo acuse entregado tres veces (mismo msg_id) deja una sola fila en node_event; GET /events con limit = 1
// recorre todas las filas por cursor sin duplicados ni omisiones; GET /heartbeats lista un latido de hace 29 días (dentro de la
// retención). La purga a los 31 días depende de la retención que fije el orquestador [ver análisis]: no se prueba aquí.
// Ejecución: node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/backend/INV-02_acuses-y-telemetria-nodo.spec.ts
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import {
  createQueues, startCore, seedSite, send, waitFor, sleep, run, count, uuid, uuidv7, iso, actor, api, ackMsg, eventMsg,
  type Queues, type Core,
} from "./SPEC-006_ingest-support.spec.ts";

let q: Queues, core: Core;
before(async () => { q = await createQueues(); core = await startCore(q.url); });
after(() => core?.stop());

test("INV-02 · R28/FE-101 · acuse ×3 = 1 fila; eventos paginados sin duplicados; latido de 29 días visible", { timeout: 180_000 }, async () => {
  const s = seedSite({ status: "active" });
  const adm = actor("admin");
  const rule = () => ({ nodeId: s.nodeId, receivedAtMs: Date.now() });
  const cid = uuid(), mid = uuidv7();
  const a = ackMsg(rule(), cid, "received", { msgId: mid });
  await send(q.url, [a, a, a]);
  await send(q.url, [eventMsg(rule(), uuidv7()), eventMsg(rule(), uuidv7(), "camera_fault")]);
  await waitFor("eventos guardados", () => count(`SELECT count(*) FROM node_event WHERE node_id='${s.nodeId}'`), (n) => n >= 3, 60_000, 500);
  await sleep(5000);
  assert.equal(count(`SELECT count(*) FROM node_event WHERE node_id='${s.nodeId}' AND msg_id='${mid}'`), 1, "el acuse repetido deja una fila");
  const total = count(`SELECT count(*) FROM node_event WHERE node_id='${s.nodeId}'`);

  const from = iso(Date.now() - 86400000), to = iso(Date.now() + 60000);
  const seen: string[] = [];
  let cursor: string | null = null, pages = 0;
  do {
    const r = await api(core, "GET", `/api/v1/nodes/${s.nodeId}/events?from=${from}&to=${to}&limit=1${cursor ? `&cursor=${encodeURIComponent(cursor)}` : ""}`, adm);
    assert.equal(r.status, 200, `GET /events -> ${r.status}`);
    assert.ok(r.body.items.length <= 1, "respeta limit");
    for (const it of r.body.items) seen.push(JSON.stringify(it));
    cursor = r.body.next_cursor ?? null;
  } while (cursor && ++pages < 20);
  assert.equal(seen.length, total, "la paginación recorre todas las filas");
  assert.equal(new Set(seen).size, total, "sin duplicados entre páginas");

  const old = Date.now() - 29 * 86400000;
  const ins = run(`INSERT INTO node_heartbeat (node_id,ts,msg_id,uptime_s,cpu_pct,mem_pct,disk_pct,soc_temp_c,throttled,queue_depth,link_type,agent_version,config_version)
 VALUES ('${s.nodeId}', to_timestamp(${old / 1000}), '${uuidv7(old)}', 100, 10, 20, 30, 45, false, 0, 'ethernet', '1.0.0', 1)`);
  assert.equal(ins.status, 0, `preparación: ${ins.err.split("\n")[0]}`);
  const h = await api(core, "GET", `/api/v1/nodes/${s.nodeId}/heartbeats?from=${iso(old - 3600000)}&to=${iso(old + 3600000)}`, adm);
  assert.equal(h.status, 200);
  assert.ok(h.body.items.some((x: any) => Math.abs(Date.parse(x.ts) - old) < 1000), "el latido de hace 29 días se lista");
});
