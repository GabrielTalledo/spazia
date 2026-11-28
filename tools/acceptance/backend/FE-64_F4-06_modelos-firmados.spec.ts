// FE-64 · FE-65 · Registro, aprobación y despliegue de modelos con firma fuera de la nube (SPEC-023; 03 D-27; RNF-18; CP-38 parcial).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención:
//  - FE-64: registrar un modelo da un contador monótono y un manifiesto estable que cumple model-manifest v1; el artefacto queda
//    pendiente de subida; una firma que no verifica se rechaza (422); aprobar exige métricas, firma y artefacto verificados,
//    y la base de datos no permite saltarse esa regla; aprobar es del administrador con segundo factor.
//  - FE-65: el alcance de operadores y administradores sobre modelos y despliegues respeta el espacio y el rol (403 por rol, 404 por espacio).
// Limitación declarada: la verificación del artefacto en S3, los trabajos de despliegue y la verificación en el nodo (CP-38, PV-14)
// requieren nube y nodo real; este escenario no los cubre y quedan para el lote 08.
// Compuerta: ACCEPT_F4=FE-64,FE-65 (o all). Presupuesto: ≤ 6 min.
// Ejecución: ACCEPT_F4=all node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/backend/FE-64_F4-06_modelos-firmados.spec.ts
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { randomBytes } from "node:crypto";
import { createQueues, startCore, seedSite, actor, api, scalar, run, ALWAYS_OPEN, type Core, type Queues } from "./SPEC-006_ingest-support.spec.ts";
import { f3Skip } from "./SPEC-002_f3-support.spec.ts";
import { skipOf, schemaErrors } from "./SPEC-019_f4-support.spec.ts";

const ENV = await f3Skip();
let q: Queues, core: Core | undefined;
before(async () => {
  if (ENV) return;
  q = await createQueues();
  core = await startCore(q.url, { SPAZIA_ASSISTANT_PROVIDER: "none" });
});
after(() => core?.stop());

const hex = (n = 32) => randomBytes(n).toString("hex");
const M = "/api/v1/model-versions";
const body = (version: string) => ({ name: "people-counter", version, sha256: hex(), input_size: 320, status: "candidate", format: "ncnn", size_bytes: 4_000_000, min_agent_version: "1.0.0", source_weights_sha256: hex() });
const metrics = { precision: 0.9, recall: 0.88, mae: 1.2, interval_coverage: 0.9, dataset_label: "conjunto de validación de prueba", evaluated_at: "2026-11-01" };
const register = async (adm: any, version: string) => {
  const r = await api(core!, "POST", M, adm, body(version));
  assert.equal(r.status, 201, `registro: ${JSON.stringify(r.body).slice(0, 200)}`);
  return r.body;
};
const uniq = () => `9.${Math.floor(Math.random() * 900) + 100}.${Math.floor(Math.random() * 900)}`;

test("FE-64 · registrar un modelo: contador monótono, artefacto pendiente de subida y manifiesto estable que cumple el esquema", { skip: skipOf("FE-64", ENV), timeout: 120_000 }, async () => {
  const adm = actor("admin", [], { mfa: true });
  const a = await register(adm, uniq()), b = await register(adm, uniq());
  assert.ok(b.counter > a.counter, "el contador solo crece");
  assert.equal(a.artifact_status, "awaiting_upload");
  assert.ok(a.upload, "se entrega el destino de subida");
  const m1 = await api(core!, "GET", `${M}/${a.model_version_id}/manifest`, adm);
  const m2 = await api(core!, "GET", `${M}/${a.model_version_id}/manifest`, adm);
  assert.equal(m1.status, 200);
  assert.equal(JSON.stringify(m1.body), JSON.stringify(m2.body), "el manifiesto es estable");
  assert.equal(schemaErrors("urn:spazia:schema:model-manifest:1", m1.body), 0);
  assert.equal((await api(core!, "POST", M, adm, { ...body(a.version), name: a.name, sha256: hex() })).status, 409, "no se repite nombre y versión");
});

test("FE-64 · una firma que no verifica se rechaza con 422 y la versión no avanza", { skip: skipOf("FE-64", ENV), timeout: 120_000 }, async () => {
  const adm = actor("admin", [], { mfa: true });
  const v = await register(adm, uniq());
  const bogus = randomBytes(64).toString("base64");
  const r = await api(core!, "PUT", `${M}/${v.model_version_id}/signature`, adm, { signature: bogus });
  assert.equal(r.status, 422);
  assert.equal((await api(core!, "PUT", `${M}/${v.model_version_id}/signature`, adm, { signature: "no-es-base64" })).status, 400);
  assert.notEqual((await api(core!, "GET", `${M}/${v.model_version_id}`, adm)).body.signature_status, "valid");
});

test("FE-64 · aprobar exige métricas, firma y artefacto verificados; la base de datos lo impone y el rol y el segundo factor también", { skip: skipOf("FE-64", ENV), timeout: 120_000 }, async () => {
  const adm = actor("admin", [], { mfa: true });
  const v = await register(adm, uniq());
  const id = v.model_version_id;
  assert.equal((await api(core!, "PUT", `${M}/${id}/metrics`, adm, metrics)).status, 200);
  assert.equal((await api(core!, "PUT", `${M}/${id}/metrics`, adm, { ...metrics, precision: 1.5 })).status, 400);
  assert.equal((await api(core!, "POST", `${M}/${id}/approve`, adm)).status, 409, "con métricas pero sin firma ni artefacto");
  assert.equal((await api(core!, "POST", `${M}/${id}/approve`, actor("admin"))).status, 403, "sin segundo factor");
  assert.equal((await api(core!, "POST", `${M}/${id}/approve`, actor("operator"))).status, 403);
  const direct = run(`UPDATE model_version SET status='approved', approved_at=now() WHERE model_version_id='${id}';`);
  assert.notEqual(direct.status, 0, "la base rechaza una aprobación incompleta");
  assert.equal(scalar(`SELECT status FROM model_version WHERE model_version_id='${id}'`), "candidate");
});

test("FE-65 · alcance por rol y por espacio sobre modelos y despliegues", { skip: skipOf("FE-65", ENV), timeout: 120_000 }, async () => {
  const mine = seedSite({ status: "active", openingHours: ALWAYS_OPEN }), theirs = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const adm = actor("admin", [], { mfa: true }), op = actor("operator", [mine.spaceId]), u = actor("user");
  const v = await register(adm, uniq());
  assert.equal((await api(core!, "POST", M, op, body(uniq()))).status, 403, "el operador no registra modelos");
  assert.equal((await api(core!, "GET", `${M}/${v.model_version_id}`, u)).status, 403);
  assert.ok([200, 403].includes((await api(core!, "GET", `${M}/${v.model_version_id}`, op)).status));
  const sp = (id: string) => `/api/v1/spaces/${id}/model-rollouts/00000000-0000-4000-8000-000000000001/abort`;
  assert.equal((await api(core!, "POST", sp(theirs.spaceId), op)).status, 404, "espacio ajeno: no se revela");
  assert.equal((await api(core!, "POST", "/api/v1/model-rollouts/00000000-0000-4000-8000-000000000001/abort", op)).status, 403, "ruta global: solo administrador");
  assert.equal((await api(core!, "GET", "/api/v1/model-rollouts/00000000-0000-4000-8000-000000000001", adm)).status, 404);
  assert.equal((await api(core!, "GET", "/api/v1/agent-releases", op)).status, 403);
});
