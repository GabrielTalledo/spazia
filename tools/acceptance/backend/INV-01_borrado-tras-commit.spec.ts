// INV-01 · Un mensaje de la cola se borra solo después de confirmar su transacción (SPEC-006 R11, R14; 03 D-05 L582; ADR-0004).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención: si el procesamiento falla (aquí, un disparador de la base que rechaza la inserción), el mensaje sigue en la cola, reaparece al
// vencer la visibilidad y se guarda cuando el fallo cesa; si el fallo es permanente, tras 5 recibos pasa a la cola de fallidos y no deja filas.
// Ejecución (Compose local con base nueva y emulador de SQS; el núcleo parte de la URL de cola de SPEC-006_ingest-support.spec.ts):
//   node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/backend/INV-01_borrado-tras-commit.spec.ts
// Duración: el segundo caso espera 5 recibos de 60 s (≈ 6 min).
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { createQueues, startCore, seedSite, send, waitFor, queueTotal, readingsMsg, stat, minuteFloor, run, scalar, sleep, count, minuteRows, uuid, type Queues, type Core, type Site } from "./SPEC-006_ingest-support.spec.ts";

let q: Queues, core: Core;
before(async () => { q = await createQueues(); core = await startCore(q.url); });
after(() => core?.stop());

/** Instala un disparador que rechaza las primeras `failures` inserciones de reading_minute del nodo; devuelve la limpieza. */
function induceFailures(s: Site, failures: number) {
  const id = uuid().replace(/-/g, "").slice(0, 12);
  const r = run(`
CREATE SEQUENCE qa_f104_seq_${id};
GRANT USAGE ON SEQUENCE qa_f104_seq_${id} TO spazia_app;
CREATE FUNCTION qa_f104_fn_${id}() RETURNS trigger LANGUAGE plpgsql AS $$
BEGIN
  IF NEW.node_id = '${s.nodeId}' AND nextval('qa_f104_seq_${id}') <= ${failures} THEN RAISE EXCEPTION 'qa: fallo inducido'; END IF;
  RETURN NEW;
END $$;
CREATE TRIGGER qa_f104_tr_${id} BEFORE INSERT ON reading_minute FOR EACH ROW EXECUTE FUNCTION qa_f104_fn_${id}();`);
  assert.equal(r.status, 0, `no se pudo instalar el fallo inducido: ${r.err.split("\n")[0]}`);
  return {
    attempts: () => Number(scalar(`SELECT CASE WHEN is_called THEN last_value ELSE 0 END FROM qa_f104_seq_${id}`)),
    cleanup: () => run(`DROP TRIGGER IF EXISTS qa_f104_tr_${id} ON reading_minute; DROP FUNCTION IF EXISTS qa_f104_fn_${id}(); DROP SEQUENCE IF EXISTS qa_f104_seq_${id};`),
  };
}

test("INV-01 · R11 · si la transacción falla el mensaje no se borra, reaparece y se guarda al cesar el fallo", { timeout: 600_000 }, async () => {
  const s = seedSite();
  const fault = induceFailures(s, 1);
  try {
    const t = Date.now();
    await send(q.url, [readingsMsg({ nodeId: s.nodeId, receivedAtMs: t }, { minutes: [[minuteFloor(t) - 600000, stat(22, 3)]] })]);
    await waitFor("primer intento fallido", () => fault.attempts(), (n) => n >= 1, 60_000, 500);
    assert.equal(await queueTotal(q.url), 1, "tras el fallo el mensaje sigue en la cola (no se borró)");
    await sleep(10_000);
    assert.equal(await queueTotal(q.url), 1, "sigue en la cola mientras dura la visibilidad");
    assert.equal(minuteRows(s), 0, "la transacción fallida no dejó filas");
    await waitFor("fila guardada en el reintento", () => minuteRows(s), (n) => n === 1, 300_000);
    await waitFor("cola vacía", () => queueTotal(q.url), (n) => n === 0, 120_000);
    assert.equal(await queueTotal(q.dlqUrl), 0, "un fallo transitorio no llega a la cola de fallidos");
    assert.equal(count(`SELECT sum(n) FROM reading_hour WHERE space_id='${s.spaceId}'`), 3, "agregado con el mensaje contado una vez");
  } finally { fault.cleanup(); }
});

test("INV-01 · R11/R14 · con fallo permanente el mensaje agota 5 recibos, pasa a fallidos y no deja filas", { timeout: 900_000 }, async () => {
  const s = seedSite();
  const fault = induceFailures(s, 1_000_000);
  try {
    const t = Date.now();
    await send(q.url, [readingsMsg({ nodeId: s.nodeId, receivedAtMs: t }, { minutes: [[minuteFloor(t) - 720000, stat(23, 2)]] })]);
    await waitFor("mensaje en la cola de fallidos", () => queueTotal(q.dlqUrl), (n) => n === 1, 600_000, 5000);
    assert.equal(await queueTotal(q.url), 0, "la cola principal quedó vacía");
    assert.equal(minuteRows(s), 0, "nunca se guardó");
    assert.ok(fault.attempts() >= 1, "el mensaje se intentó procesar");
  } finally { fault.cleanup(); }
});
