// INV-15 · Corte real por certificado y reactivación manual con TOTP reciente (SPEC-006 R27; 03 §6 L1726, §8 L2125; DLT-028).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención: un admin con TOTP reciente pone un nodo en cuarentena manual: el núcleo desactiva (INACTIVE) una sola vez el
// certificado que devuelve ListThingPrincipals, el nodo queda cortado y hay 1 fila de auditoría. La reactivación sin TOTP
// reciente da 403 sin tocar el certificado; con TOTP lo activa (ACTIVE), retira la cuarentena y deja otra fila. Un operator: 403 y el corte sin TOTP también.
// Escribe audit_log: CP-39 (precondición de una hora sin auditoría) debe correr antes o sobre una base nueva.
// Ejecución: node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/backend/INV-15_corte-real-y-reactivacion.spec.ts
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import {
  createQueues, startCore, seedSite, scalar, count, actor, api, startFakeIot, iotEnv, type Queues, type Core, type FakeIot,
} from "./SPEC-006_ingest-support.spec.ts";

let q: Queues, core: Core, iot: FakeIot;
before(async () => { iot = await startFakeIot(); q = await createQueues(); core = await startCore(q.url, iotEnv(iot)); });
after(() => { core?.stop(); iot?.stop(); });

test("INV-15 · R27 · corte manual INACTIVE una vez con auditoría; reactivación solo con TOTP reciente", async () => {
  const s = seedSite({ status: "active" });
  const admMfa = actor("admin", [], { mfa: true }), admNoMfa = actor("admin", [], { mfa: false }), op = actor("operator", [s.spaceId]);
  const cert = iot.certIdOf(s.nodeId);
  const certCalls = (status: string) => iot.calls.filter((c) => c.op === "UpdateCertificate" && c.certId === cert && c.status === status).length;
  const qstate = () => scalar(`SELECT coalesce(quarantine_state,'none') FROM node WHERE node_id='${s.nodeId}'`);
  const audits = () => count(`SELECT count(*) FROM audit_log WHERE entity_id='${s.nodeId}'`);
  const path = `/api/v1/nodes/${s.nodeId}/quarantine`;

  assert.equal((await api(core, "POST", path, op, {})).status, 403, "operator no puede cortar");
  assert.equal((await api(core, "POST", path, admNoMfa, {})).status, 403, "el corte manual también exige TOTP reciente (DLT-028)");
  assert.equal(certCalls("INACTIVE"), 0, "sin TOTP no se toca el certificado");
  assert.equal(audits(), 0, "un corte rechazado no deja auditoría");
  const r = await api(core, "POST", path, admMfa, {});
  assert.ok(r.status >= 200 && r.status < 300, `corte -> ${r.status}`);
  assert.equal(certCalls("INACTIVE"), 1, "una sola desactivación del certificado del Thing");
  assert.equal(qstate(), "cut");
  assert.equal(audits(), 1, "1 fila de auditoría por el corte");

  assert.equal((await api(core, "POST", `${path}/release`, admNoMfa, {})).status, 403, "sin TOTP reciente");
  assert.equal(certCalls("ACTIVE"), 0, "sin TOTP no se toca el certificado");
  const rel = await api(core, "POST", `${path}/release`, admMfa, {});
  assert.ok(rel.status >= 200 && rel.status < 300, `reactivación -> ${rel.status}`);
  assert.equal(certCalls("ACTIVE"), 1);
  assert.equal(qstate(), "none", "la cuarentena se retira");
  assert.equal(audits(), 2, "1 fila de auditoría por la reactivación");
});
