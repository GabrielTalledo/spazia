// CP-15 · Configuración por el Shadow config: validación previa y diferencia hasta igualar (SPEC-006 R24; RF-04; 03 D-07 L862; SPEC-007).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención: un operator del espacio publica la configuración por la ruta espejo; un documento {"state":{"desired":…}} de más
// de 8192 B o uno fuera de node-config/2 se rechaza (400/422) sin ninguna llamada al Shadow; uno válido se escribe una sola vez
// en el Shadow con nombre «config» del Thing = node_id, y GET …/config muestra desired, reported y in_sync = false hasta que el
// nodo informa la misma versión. El Shadow es la fuente: no hay copia local que contradiga lo que informa el nodo.
// IoT se simula con un servidor HTTP local (startFakeIot); el núcleo usa su adaptador real apuntado a él.
// El p95 ≤ 5 s de reported = desired necesita un nodo real o emulado: lo mide LOTE-F1-11 [fuera de este escenario].
// Ejecución: node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/backend/CP-15_config-shadow.spec.ts
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import {
  createQueues, startCore, seedSite, actor, api, startFakeIot, iotEnv, waitFor, ROOT, type Queues, type Core, type FakeIot,
} from "./SPEC-006_ingest-support.spec.ts";

let q: Queues, core: Core, iot: FakeIot;
before(async () => { iot = await startFakeIot(); q = await createQueues(); core = await startCore(q.url, iotEnv(iot)); });
after(() => { core?.stop(); iot?.stop(); });

const example = (rel: string) => JSON.parse(readFileSync(join(ROOT, "contracts", "examples", rel), "utf-8"));
const shadowWrites = (thing: string) => iot.calls.filter((c) => c.op === "UpdateThingShadow" && c.thing === thing);
const REPORTED_V1 = { config_version: 1, agent_version: "1.0.0", config_error: null };

test("CP-15 · R24 · 9 KB o fuera de node-config/2 se rechazan sin tocar el Shadow; uno válido se escribe una vez y la diferencia se ve hasta igualar", async () => {
  const s = seedSite({ status: "active" });
  const op = actor("operator", [s.spaceId]);
  iot.setDesired(s.nodeId, { schema: "node-config/2", version: 1 });       // Shadow vigente en versión 1 e igualado
  iot.setReported(s.nodeId, REPORTED_V1);
  const path = `/api/v1/spaces/${s.spaceId}/nodes/${s.nodeId}/config`;
  const before = shadowWrites(s.nodeId).length;

  const big = { schema: "node-config/2", version: 2, notes: "x".repeat(9216 - 60) };   // tolerado por el esquema (X-02), pero ≈ 9 KB
  assert.ok(Buffer.byteLength(JSON.stringify({ state: { desired: big } })) > 8192, "precondición: documento > 8192 B");
  const r1 = await api(core, "PUT", path, op, big);
  assert.ok([400, 422].includes(r1.status), `documento de 9 KB -> ${r1.status}`);

  const bad = { ...example("node-config/invalid/publish-under-30s.json"), version: 2 };
  const r2 = await api(core, "PUT", path, op, bad);
  assert.ok([400, 422].includes(r2.status), `documento fuera de node-config/2 -> ${r2.status}`);
  assert.equal(shadowWrites(s.nodeId).length, before, "ninguna llamada al Shadow por documentos rechazados");

  const good = { ...example("node-config/valid/minimal-defaults.json"), version: 2 };
  const r3 = await api(core, "PUT", path, op, good);
  assert.equal(r3.status, 202, `documento válido -> ${r3.status} ${JSON.stringify(r3.body)?.slice(0, 200)}`);
  const writes = shadowWrites(s.nodeId).slice(before);
  assert.equal(writes.length, 1, "una sola escritura del Shadow");
  assert.equal(writes[0].shadow, "config", "Shadow con nombre config (SPEC-007)");
  assert.ok((writes[0].bytes ?? 0) <= 8192);
  assert.equal(writes[0].payload?.state?.desired?.version, 2, "la escritura lleva state.desired con la versión nueva");

  const g1 = await api(core, "GET", `/api/v1/nodes/${s.nodeId}/config`, op);
  assert.equal(g1.status, 200);
  assert.equal(g1.body.desired?.version, 2);
  assert.equal(g1.body.in_sync, false, "mientras el nodo informa la versión 1 hay diferencia");

  iot.setReported(s.nodeId, { ...REPORTED_V1, config_version: 2 });        // el nodo aplica y lo informa
  await waitFor("in_sync tras reported = desired", async () => (await api(core, "GET", `/api/v1/nodes/${s.nodeId}/config`, op)).body?.in_sync, (v) => v === true, 15_000, 1000);
});
