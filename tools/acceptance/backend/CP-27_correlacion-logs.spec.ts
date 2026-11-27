// CP-27 · Correlación de registros de punta a punta (RNF-08; 03 §7; SD-13; FE-63; DLT-017).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención: un mensaje del nodo con msg_id y traceparent deja en el registro de la aplicación entradas que se encuentran por ese
// msg_id y por su identificador de correlación, con la misma traza W3C; la consulta respeta el alcance (un operador sin el
// espacio no ve esas entradas) y es solo de lectura.
// Presupuesto: ≤ 3 min.
// Ejecución: node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/backend/CP-27_correlacion-logs.spec.ts
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { createQueues, startCore, seedSite, send, waitFor, actor, api, uuidv7, minuteFloor, ALWAYS_OPEN, type Core, type Queues } from "./SPEC-006_ingest-support.spec.ts";
import { f3Skip, multiReadings, newTraceparent } from "./SPEC-002_f3-support.spec.ts";

const SKIP = await f3Skip();
let q: Queues, core: Core | undefined;
before(async () => { if (SKIP) return; q = await createQueues(); core = await startCore(q.url); });
after(() => core?.stop());

const traceId = (tp: string | null | undefined) => (tp ?? "").split("-")[1] ?? "";

test("CP-27 · RNF-08 · msg_id y traceparent del nodo encuentran sus registros; el alcance se respeta", { skip: SKIP, timeout: 150_000 }, async () => {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const adm = actor("admin");
  const op = actor("operator", [s.spaceId]);
  const stranger = actor("operator", []);
  const msgId = uuidv7();
  const tp = newTraceparent();
  const at = minuteFloor(Date.now()) - 60_000;
  await send(q.url, [multiReadings(s, [[at, { temperature: 21.5 }]], { reason: "periodic", msgId, traceparent: tp })]);

  const byMsg = await waitFor("registros del mensaje", async () => (await api(core!, "GET", `/api/v1/app-logs?msg_id=${msgId}`, adm)).body?.items ?? [],
    (xs: any[]) => xs.length >= 1, 90_000, 2000);
  assert.ok(byMsg.every((e: any) => e.msg_id === msgId), "solo entradas de ese mensaje");
  assert.ok(byMsg.some((e: any) => traceId(e.traceparent) === traceId(tp)), "conservan la traza W3C del nodo");
  for (const e of byMsg) for (const k of ["ts", "level", "module", "message"]) assert.ok(e[k], `entrada con ${k}`);

  const corr = byMsg.find((e: any) => e.correlation_id)?.correlation_id;
  assert.ok(corr, "las entradas llevan identificador de correlación");
  const byCorr = await api(core!, "GET", `/api/v1/app-logs?correlation_id=${encodeURIComponent(corr)}`, adm);
  assert.equal(byCorr.status, 200);
  assert.ok(byCorr.body.items.length >= 1 && byCorr.body.items.every((e: any) => e.correlation_id === corr), "la correlación reúne sus entradas");

  const mine = await api(core!, "GET", `/api/v1/app-logs?space_id=${s.spaceId}&msg_id=${msgId}`, op);
  assert.equal(mine.status, 200, "el operador consulta su espacio");
  const other = await api(core!, "GET", `/api/v1/app-logs?msg_id=${msgId}`, stranger);
  assert.ok(other.status === 403 || (other.status === 200 && other.body.items.length === 0), `un operador sin el espacio no ve esas entradas (${other.status})`);
  const otherSpace = await api(core!, "GET", `/api/v1/app-logs?space_id=${s.spaceId}`, stranger);
  assert.ok(otherSpace.status === 403 || otherSpace.status === 404, `espacio fuera de alcance (${otherSpace.status})`);
  assert.equal((await api(core!, "GET", "/api/v1/app-logs", actor("user"))).status, 403, "user no lee registros");
  assert.equal((await api(core!, "DELETE", `/api/v1/app-logs?msg_id=${msgId}`, adm)).status >= 400, true, "el registro no se borra por la API");
});
