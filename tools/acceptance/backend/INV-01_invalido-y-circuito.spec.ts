// INV-01 · Mensaje inválido y base caída (SPEC-006 R14, R47; 03 D-05 L582; ADR-0004; RNF-08 parcial).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención: un mensaje que no valida se rechaza con su motivo, no vuelve a la cola y no frena al siguiente; con la base caída
// el circuito se abre sin gastar recibos y, al volver la base, no hay mensajes perdidos ni en la cola de fallidos.
// Ejecución (Compose local con base nueva, emulador de SQS y SPAZIA_DB_CONTAINER = contenedor de PostgreSQL):
//   node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/backend/INV-01_invalido-y-circuito.spec.ts
// SPAZIA_QA_OUTAGE_S fija la duración de la caída (600 s por defecto, criterio de R14; solo ese valor sirve como evidencia).
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { createQueues, startCore, seedSite, send, waitFor, queueTotal, readingsMsg, stat, minuteFloor, sleep, minuteRows, dbContainer, uuidv7, iso, type Queues, type Core } from "./SPEC-006_ingest-support.spec.ts";


// El arnés simula received_at: una ráfaga con el mismo instante sería un nodo desbocado (R46). Se separa a 4 msg/s por nodo (250 ms).
const respace = <T extends { node_id: string; received_at: number; sent_at: string }>(msgs: T[], endMs = Date.now()): T[] => {
  const idx = new Map<string, number>(); const total = new Map<string, number>();
  msgs.forEach((m) => total.set(m.node_id, (total.get(m.node_id) ?? 0) + 1));
  return msgs.map((m) => { const i = idx.get(m.node_id) ?? 0; idx.set(m.node_id, i + 1);
    const at = endMs - ((total.get(m.node_id) as number) - i) * 250; return { ...m, received_at: at, sent_at: iso(at) }; });
};

let q: Queues, core: Core;
before(async () => { q = await createQueues(); core = await startCore(q.url); });
after(() => { try { dbContainer("unpause"); } catch { /* ya estaba activa */ } core?.stop(); });

test("INV-01 · R14/R47 · el inválido se rechaza con motivo, no reaparece y no frena al válido siguiente", { timeout: 600_000 }, async () => {
  const s = seedSite();
  const t = Date.now(), rule = { nodeId: s.nodeId, receivedAtMs: t };
  const ts = minuteFloor(t) - 600000;
  const badN = readingsMsg(rule, { minutes: [[ts, { mean: 20, min: 19, max: 21, n: -1 }]] });
  const noMsgId: Record<string, unknown> = readingsMsg(rule, { minutes: [[ts + 60000, stat(20)]] });
  delete noMsgId.msg_id;
  const wrongReason = readingsMsg(rule, { reason: "on_change", minutes: [[ts + 120000, stat(20)]] });   // readings solo admite periodic y backfill
  const notJson = "esto no es json";
  const good = readingsMsg(rule, { minutes: [[ts + 180000, stat(24, 5)]] });
  const sp = respace([badN, wrongReason, good]);   // mismo nodo: 4 msg/s; noMsgId y notJson no se espacian
  await send(q.url, [sp[0], noMsgId, sp[1], notJson, sp[2]]);
  await waitFor("el válido se guarda", () => minuteRows(s), (n) => n === 1, 90_000);
  await waitFor("cola vacía", () => queueTotal(q.url), (n) => n === 0, 90_000);
  await sleep(75_000);                                              // más que la visibilidad (60 s): lo rechazado no vuelve
  assert.equal(await queueTotal(q.url), 0, "ningún inválido reapareció");
  assert.equal(await queueTotal(q.dlqUrl), 0, "ningún inválido llegó a la cola de fallidos");
  assert.equal(minuteRows(s), 1, "solo el válido dejó telemetría");
  const log = core.log();
  assert.match(log, /schema_invalid/, "el registro del núcleo nombra el motivo schema_invalid");
  assert.ok(log.includes(badN.msg_id), "el registro lleva el msg_id del rechazado");
});

test("INV-01 · R14 · base caída: el circuito suspende el sondeo y al volver no hay mensajes perdidos ni en fallidos", { timeout: 2_400_000 }, async () => {
  const s = seedSite();
  const outageS = Number(process.env.SPAZIA_QA_OUTAGE_S ?? 600);
  const t = Date.now(), rule = { nodeId: s.nodeId, receivedAtMs: t };
  const first = minuteFloor(t) - 2 * 86400000;
  const N = 200;
  const msgs = Array.from({ length: N }, (_, i) => readingsMsg(rule, { msgId: uuidv7(t + i), minutes: [[first + i * 60000, stat(20 + (i % 5), 2)]] }));
  dbContainer("pause");
  try {
    await send(q.url, respace(msgs));
    await sleep(outageS * 1000);
    assert.equal(await queueTotal(q.dlqUrl), 0, "con la base caída ningún mensaje se agotó hacia fallidos (circuito abierto)");
    assert.equal(await queueTotal(q.url), N, "ningún mensaje se borró mientras la base estuvo caída");
  } finally { dbContainer("unpause"); }
  await waitFor("base disponible", () => { try { return minuteRows(s); } catch { return -1; } }, (n) => n >= 0, 120_000, 3000);
  await waitFor("los 200 mensajes guardados", () => minuteRows(s), (n) => n === N, 420_000, 5000);
  await waitFor("cola vacía", () => queueTotal(q.url), (n) => n === 0, 180_000);
  assert.equal(minuteRows(s), N, "0 mensajes perdidos");
  assert.equal(await queueTotal(q.dlqUrl), 0, "0 mensajes en fallidos");
});
