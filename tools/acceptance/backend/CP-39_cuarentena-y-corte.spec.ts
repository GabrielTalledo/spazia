// CP-39 · Cuarentena por tasa y corte automático (SPEC-006 R46, R47; INV-15; DLT-028; 03 D-05 L576, L2100 y L2125).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención: la tasa se mide con el reloj de received_at (no con el del consumidor): un atraso de la cola no es una ráfaga;
// > 5 msg/s deja al nodo en quarantined y descarta el exceso; 100 msg/s durante 10 s lo corta (cut) con 1 fila de auditoría,
// y un segundo nodo en la misma hora solo queda en quarantined. La llamada al puerto DeviceGateway no es observable desde fuera:
// la cubre la prueba del implementador [NO VERIFICADO aquí]; este escenario comprueba el estado del nodo y audit_log.
// Precondición: ninguna fila en audit_log en la última hora (el tope de 1 corte por hora es de toda la flota); con base nueva se cumple.
// Ejecución: node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/backend/CP-39_cuarentena-y-corte.spec.ts
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { createQueues, startCore, seedSite, send, waitFor, queueTotal, readingsMsg, stat, minuteFloor, scalar, count, minuteRows, type Queues, type Core, type Site } from "./SPEC-006_ingest-support.spec.ts";

let q: Queues, core: Core;
before(async () => { q = await createQueues(); core = await startCore(q.url); });
after(() => core?.stop());

const state = (s: Site) => scalar(`SELECT coalesce(quarantine_state,'none')||'|'||status FROM node WHERE node_id='${s.nodeId}'`);
const audits = (s: Site) => count(`SELECT count(*) FROM audit_log WHERE entity_id='${s.nodeId}'`);

/** n mensajes de readings de un nodo con received_at espaciado `gapMs` desde `startMs`; cada uno con su minuto `ts` (separados `tsStepMs`). */
function burst(s: Site, n: number, startMs: number, gapMs: number, tsEndMs: number, tsStepMs: number, reason = "periodic") {
  return Array.from({ length: n }, (_, i) =>
    readingsMsg({ nodeId: s.nodeId, receivedAtMs: Math.round(startMs + i * gapMs) }, { reason, minutes: [[tsEndMs - (n - i) * tsStepMs, stat(20 + (i % 7))]] }));
}

test("CP-39 · R46 · 600 mensajes de atraso con ts cada 60 s, recibidos a 4 msg/s, no disparan nada: el nodo sigue active", { timeout: 600_000 }, async () => {
  const s = seedSite();
  const start = minuteFloor(Date.now()) - 3 * 3600000;
  await send(q.url, burst(s, 600, start, 250, start, 60000, "backfill"));     // consumidos en segundos, pero recibidos a 4 msg/s
  await waitFor("600 filas", () => minuteRows(s), (n) => n >= 600, 240_000);
  await waitFor("cola vacía", () => queueTotal(q.url), (n) => n === 0, 60_000);
  assert.equal(minuteRows(s), 600, "ninguno se descartó por tasa");
  assert.equal(state(s), "none|active", "sin cuarentena y sin cambio de estado");
  assert.equal(audits(s), 0);
});

test("CP-39 · R46/R47 · 6 msg/s durante 5 s dejan al nodo en quarantined y el exceso se descarta sin telemetría", { timeout: 600_000 }, async () => {
  const s = seedSite();
  const start = minuteFloor(Date.now()) - 4 * 3600000;
  await send(q.url, burst(s, 30, start, 1000 / 6, start, 60000));
  await waitFor("nodo en cuarentena", () => state(s), (v) => v.startsWith("quarantined"), 120_000);
  await waitFor("cola vacía", () => queueTotal(q.url), (n) => n === 0, 60_000);
  assert.equal(state(s), "quarantined|active", "cuarentena, no corte");
  assert.ok(minuteRows(s) < 30, `el exceso se descartó: ${minuteRows(s)} de 30 guardadas`);
  assert.equal(audits(s), 0, "la cuarentena sola no es un corte");
  assert.equal(await queueTotal(q.dlqUrl), 0, "lo descartado por tasa se borra, no va a fallidos");
});

test("CP-39 · R46/INV-15 · 120 msg/s durante 10 s cortan el nodo con 1 fila de auditoría; un segundo nodo en la misma hora solo queda en quarantined", { timeout: 900_000 }, async () => {
  const recent = count(`SELECT count(*) FROM audit_log WHERE ts > now() - interval '1 hour'`);
  assert.equal(recent, 0, "precondición: la flota no tuvo cortes ni auditoría en la última hora (usa una base nueva o espera)");
  const a = seedSite(), b = seedSite();
  const hour = Math.floor(Date.now() / 3600000) * 3600000;
  const tA = hour + 10 * 60000, tB = hour + 30 * 60000;                       // misma hora de received_at, nodos distintos
  const end = minuteFloor(Date.now()) - 2 * 3600000;
  await send(q.url, burst(a, 1200, tA, 1000 / 120, end, 60000));
  await waitFor("nodo A cortado", () => state(a), (v) => v.startsWith("cut"), 240_000);
  await waitFor("cola vacía", () => queueTotal(q.url), (n) => n === 0, 120_000);
  assert.equal(state(a), "cut|active");
  assert.equal(audits(a), 1, "exactamente 1 fila de auditoría del corte");
  assert.ok(minuteRows(a) < 1200, "tras el corte el exceso no se guarda");

  await send(q.url, burst(b, 1200, tB, 1000 / 120, end, 60000));
  await waitFor("nodo B en cuarentena", () => state(b), (v) => v.startsWith("quarantined") || v.startsWith("cut"), 240_000);
  await waitFor("cola vacía", () => queueTotal(q.url), (n) => n === 0, 120_000);
  assert.equal(state(b), "quarantined|active", "el segundo nodo de la hora no se corta automáticamente");
  assert.equal(audits(b), 0, "sin auditoría de corte para el segundo nodo");
  assert.equal(audits(a), 1, "el corte del primero no se repitió");
});
