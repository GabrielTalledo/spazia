// INV-02 · Ingesta idempotente por la cola (SPEC-006 R12; RNF-06, RNF-05, RF-03; data-model AP-06 y AP-07; INV-18).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención: lo repetido (reentrega MQTT, reintento de la cola, reenvío local) deja una sola fila y no altera los agregados.
// Ejecución (Compose local con base nueva y emulador de SQS; ver SPEC-006_ingest-support.spec.ts):
//   node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/backend/INV-02_ingesta-idempotente.spec.ts
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { createQueues, startCore, seedSite, send, waitFor, queueTotal, readingsMsg, eventMsg, stat, minuteFloor, uuidv7, count, scalar, minuteRows, iso, type Queues, type Core } from "./SPEC-006_ingest-support.spec.ts";


// El arnés simula received_at: una ráfaga con el mismo instante sería un nodo desbocado (R46). Se separa a 4 msg/s por nodo (250 ms).
const respace = <T extends { node_id: string; received_at: number; sent_at: string }>(msgs: T[], endMs = Date.now()): T[] => {
  const idx = new Map<string, number>(); const total = new Map<string, number>();
  msgs.forEach((m) => total.set(m.node_id, (total.get(m.node_id) ?? 0) + 1));
  return msgs.map((m) => { const i = idx.get(m.node_id) ?? 0; idx.set(m.node_id, i + 1);
    const at = endMs - ((total.get(m.node_id) as number) - i) * 250; return { ...m, received_at: at, sent_at: iso(at) }; });
};

let q: Queues, core: Core;
before(async () => { q = await createQueues(); core = await startCore(q.url); });
after(() => core?.stop());

test("INV-02 · R12/RNF-06 · 1000 mensajes enviados 3 veces dejan 1000 filas y agregados sin doble conteo", async () => {
  const s = seedSite();
  const received = Date.now();
  const first = minuteFloor(received) - 3 * 86400000;           // 1000 minutos consecutivos, desde hace 3 días
  const msgs = Array.from({ length: 1000 }, (_, i) => readingsMsg({ nodeId: s.nodeId, receivedAtMs: received }, { minutes: [[first + i * 60000, stat(20 + (i % 10), 6)]] }));
  const all = [...msgs, ...msgs, ...msgs].sort((a, b) => (a.msg_id.slice(-6) < b.msg_id.slice(-6) ? -1 : 1)); // mezcla de las tres entregas
  await send(q.url, respace(all));
  await waitFor("1000 filas de reading_minute", () => minuteRows(s), (n) => n >= 1000, 240_000);
  await waitFor("cola vacía", () => queueTotal(q.url), (n) => n === 0, 120_000);
  assert.equal(minuteRows(s), 1000, "duplicados = 0: 1000 filas, no más");
  assert.equal(count(`SELECT count(DISTINCT ts) FROM reading_minute WHERE space_id='${s.spaceId}'`), 1000);
  // Un duplicado no toca los agregados: n de hora y de día = suma de n de los minutos (6 × 1000), no el triple.
  assert.equal(count(`SELECT sum(n) FROM reading_hour WHERE space_id='${s.spaceId}'`), 6000, "reading_hour.n");
  assert.equal(count(`SELECT sum(n) FROM reading_day WHERE space_id='${s.spaceId}'`), 6000, "reading_day.n");
  const drift = scalar(`SELECT count(*) FROM reading_hour h WHERE h.space_id='${s.spaceId}' AND (
      h.n <> (SELECT sum(m.n) FROM reading_minute m WHERE m.space_id=h.space_id AND m.variable_id=h.variable_id AND m.ts >= h.hour AND m.ts < h.hour + interval '1 hour')
      OR abs(h.mean - (SELECT sum(m.mean*m.n)/sum(m.n) FROM reading_minute m WHERE m.space_id=h.space_id AND m.variable_id=h.variable_id AND m.ts >= h.hour AND m.ts < h.hour + interval '1 hour')) > 0.001)`);
  assert.equal(drift, "0", "cada hora coincide con su recálculo desde los minutos (INV-18)");
});

test("INV-02 · R12 · un event repetido 5 veces deja 1 fila, y el mismo msg_id de otro nodo es otra fila", async () => {
  const a = seedSite(), b = seedSite();
  const m = uuidv7(), t = Date.now();
  await send(q.url, respace([...Array(5)].map(() => eventMsg({ nodeId: a.nodeId, receivedAtMs: t }, m))));
  await send(q.url, [eventMsg({ nodeId: b.nodeId, receivedAtMs: t }, m)]);
  await waitFor("event de ambos nodos", () => count(`SELECT count(*) FROM node_event WHERE msg_id='${m}'`), (n) => n >= 2, 120_000);
  await waitFor("cola vacía", () => queueTotal(q.url), (n) => n === 0, 120_000);
  assert.equal(count(`SELECT count(*) FROM node_event WHERE node_id='${a.nodeId}' AND msg_id='${m}'`), 1, "event ×5 = 1 fila");
  assert.equal(count(`SELECT count(*) FROM node_event WHERE node_id='${b.nodeId}' AND msg_id='${m}'`), 1, "mismo msg_id en otro nodo");
});

test("INV-02 · R12 · el mismo msg_id de otro nodo en otro espacio no se descarta como duplicado", async () => {
  const a = seedSite(), b = seedSite();
  const m = uuidv7(), t = Date.now(), ts = minuteFloor(t) - 600000;
  await send(q.url, [
    readingsMsg({ nodeId: a.nodeId, receivedAtMs: t }, { msgId: m, minutes: [[ts, stat(21)]] }),
    readingsMsg({ nodeId: b.nodeId, receivedAtMs: t }, { msgId: m, minutes: [[ts, stat(22)]] }),
  ]);
  await waitFor("una fila en cada espacio", () => minuteRows(a) + minuteRows(b), (n) => n >= 2, 120_000);
  assert.equal(minuteRows(a), 1);
  assert.equal(minuteRows(b), 1);
});
