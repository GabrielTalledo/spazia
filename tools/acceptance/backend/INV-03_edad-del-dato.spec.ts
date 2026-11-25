// INV-03 · Edad del dato calculada en el servidor y «sin dato» tras 2 periodos (SPEC-006 R19; RF-07, RNF-01, X-19, DLT-034; 03 D-05 L579, L588–L595).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención: GET /current devuelve por variable su edad en segundos medida por el servidor desde el minuto del valor
// (o desde su ingreso si la fila está marcada ts_skewed), y valor nulo («sin dato», nunca 0) cuando la edad supera
// 2 periodos: 60 s dentro del horario del espacio y 300 s fuera de él. El reloj del servidor es el real: los casos dejan
// margen frente al borde (el borde exacto lo cubre la prueba del implementador con reloj fijo).
// Ejecución: node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/backend/INV-03_edad-del-dato.spec.ts
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import {
  createQueues, startCore, seedSite, send, waitFor, readingsMsg, stat, minuteFloor, sleep, actor, api, ALWAYS_OPEN,
  minuteRows, type Queues, type Core, type Site,
} from "./SPEC-006_ingest-support.spec.ts";

let q: Queues, core: Core;
before(async () => { q = await createQueues(); core = await startCore(q.url); });
after(() => core?.stop());

/** Espera a que falten ≥ 45 s para el siguiente minuto, para que la edad no cruce un borde durante el caso. */
async function earlyInMinute() { while (Date.now() % 60000 > 15000) await sleep(1000); }

async function current(s: Site, code = "temperature") {
  const who = actor("operator", [s.spaceId]);
  const r = await api(core, "GET", `/api/v1/spaces/${s.spaceId}/current`, who);
  assert.equal(r.status, 200, `GET /current -> ${r.status}`);
  const v = (r.body?.variables ?? []).find((x: any) => x.code === code);
  assert.ok(v, `la respuesta trae la variable ${code}`);
  return v;
}
async function ingest(s: Site, tsMs: number, value: number, sentAtMs?: number) {
  const before = minuteRows(s);
  await send(q.url, [readingsMsg({ nodeId: s.nodeId, receivedAtMs: Date.now() }, { sentAtMs, minutes: [[tsMs, stat(value, 6)]] })]);
  await waitFor("lectura guardada", () => minuteRows(s), (n) => n > before, 60_000, 500);
}

test("INV-03 · R19 · en horario (periodo 60 s): un valor de ~1 periodo se muestra con su edad; uno de ≥ 4 periodos dice «sin dato» y trae la edad", async () => {
  const fresh = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const old = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  await earlyInMinute();
  const tsFresh = minuteFloor(Date.now()) - 60000;           // edad entre 60 y ~80 s
  const tsOld = minuteFloor(Date.now()) - 240000;            // edad ≥ 240 s > 2 × 60
  await ingest(fresh, tsFresh, 23.4);
  await ingest(old, tsOld, 24.1);

  const a = await current(fresh);
  const expectA = (Date.now() - tsFresh) / 1000;
  assert.equal(typeof a.value, "number", "con edad < 2 periodos el valor se muestra");
  assert.ok(Math.abs(a.value - 23.4) < 0.05, `valor del minuto: ${a.value}`);
  assert.equal(typeof a.age_s, "number", "cada valor lleva age_s calculado en el servidor");
  assert.ok(Math.abs(a.age_s - expectA) <= 5, `age_s ${a.age_s} frente a ${expectA.toFixed(0)} medidos desde el minuto`);
  assert.notEqual(a.stale, true);

  const b = await current(old);
  const expectB = (Date.now() - tsOld) / 1000;
  assert.equal(b.value, null, "con edad > 2 periodos el valor es nulo («sin dato»), nunca 0 ni el último valor");
  assert.equal(b.stale, true, "la respuesta marca el dato como vencido");
  assert.ok(Math.abs(b.age_s - expectB) <= 5, `age_s ${b.age_s} frente a ${expectB.toFixed(0)}`);
});

test("INV-03 · R19/DLT-034 · fuera de horario (periodo 300 s): un valor de 4 minutos aún se muestra; uno de 12 minutos dice «sin dato»", async () => {
  const closedA = seedSite({ status: "active", openingHours: {} });   // sin franjas: siempre fuera de horario
  const closedB = seedSite({ status: "active", openingHours: {} });
  await earlyInMinute();
  const tsA = minuteFloor(Date.now()) - 240000;               // 240–260 s < 600 s
  const tsB = minuteFloor(Date.now()) - 720000;               // ≥ 720 s > 600 s
  await ingest(closedA, tsA, 19.8);
  await ingest(closedB, tsB, 18.2);
  const a = await current(closedA);
  assert.equal(typeof a.value, "number", "fuera de horario el periodo es 300 s: 4 minutos no es «sin dato»");
  assert.ok(Math.abs(a.age_s - (Date.now() - tsA) / 1000) <= 5);
  const b = await current(closedB);
  assert.equal(b.value, null, "12 minutos fuera de horario superan 2 × 300 s");
  assert.ok(b.age_s >= 715, `age_s ${b.age_s}`);
});

test("INV-03 · R19/X-19 · una fila marcada ts_skewed mide la edad desde su ingreso, no desde un minuto de reloj desfasado", async () => {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  await earlyInMinute();
  const ts = minuteFloor(Date.now()) - 300000;                // minuto de hace 5 min según el reloj del nodo
  const received = Date.now();
  await ingest(s, ts, 27.5, received - 600000);               // sent_at 10 min antes de received_at: fila marcada
  const v = await current(s);
  assert.equal(typeof v.value, "number", "la fila recién ingresada no es «sin dato» aunque su minuto parezca viejo");
  assert.ok(v.age_s >= 0 && v.age_s < 60, `age_s medido desde el ingreso: ${v.age_s}`);
});
