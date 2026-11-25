// SPEC-006 · Lo atrasado se guarda pero no sale en vivo (SPEC-006 R15; 03 D-05 L573).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención: un mensaje con reason = backfill, o uno cuyo minuto tiene más de 2 periodos de antigüedad, se guarda en la base
// pero no produce ningún evento state por /stream; una lectura periódica al día del mismo espacio sí lo produce (control de
// que el flujo funciona). La parte «sin abrir alertas» es de F2 (alerting) y no se prueba aquí.
// Ejecución: node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/backend/SPEC-006_backfill-sin-vivo.spec.ts
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import {
  createQueues, startCore, seedSite, send, waitFor, readingsMsg, stat, minuteFloor, sleep, actor, openStream, statesFor,
  minuteRows, ALWAYS_OPEN, type Queues, type Core,
} from "./SPEC-006_ingest-support.spec.ts";

let q: Queues, core: Core;
before(async () => { q = await createQueues(); core = await startCore(q.url); });
after(() => core?.stop());

test("SPEC-006 · R15 · backfill y lecturas de más de 2 periodos se guardan sin evento en vivo; la lectura al día sí sale", async () => {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN });   // periodo 60 s
  const op = actor("operator", [s.spaceId]);
  const stream = await openStream(core, op);
  assert.equal(stream.status, 200);
  try {
    await sleep(1500);
    const now = minuteFloor(Date.now());
    const rule = () => ({ nodeId: s.nodeId, receivedAtMs: Date.now() });

    const t0 = Date.now();
    await send(q.url, [readingsMsg(rule(), { reason: "backfill", minutes: [[now - 120000, stat(22.2)], [now - 60000, stat(22.4)]] })]);
    await waitFor("backfill guardado", () => minuteRows(s), (n) => n === 2, 60_000, 500);
    await sleep(3000);
    assert.equal(statesFor(stream, s.spaceId, t0).length, 0, "un backfill no sale por el flujo en vivo");

    const t1 = Date.now();
    await send(q.url, [readingsMsg(rule(), { minutes: [[now - 600000, stat(21.0)]] })]);   // periodic, pero de hace ~10 periodos
    await waitFor("lectura vieja guardada", () => minuteRows(s), (n) => n === 3, 60_000, 500);
    await sleep(3000);
    assert.equal(statesFor(stream, s.spaceId, t1).length, 0, "una lectura de más de 2 periodos no sale en vivo");

    const t2 = Date.now();
    await send(q.url, [readingsMsg(rule(), { minutes: [[minuteFloor(Date.now()), stat(23.0)]] })]);
    await waitFor("evento de la lectura al día", () => statesFor(stream, s.spaceId, t2).length, (n) => n > 0, 30_000, 250);
  } finally { stream.close(); }
});
