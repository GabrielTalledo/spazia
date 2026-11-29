// FE-54 · Rotación de certificado con solicitud de firma del nodo (SPEC-027 R5 a R7; ADR-0028). Escenario protegido: `qa`.
// Intención: el anterior se revoca solo después de que el nodo informa que conectó con el nuevo; si no conecta, se revoca el
// nuevo y el anterior sigue; una solicitud ajena no se firma; la clave privada no aparece en ningún mensaje ni registro.
// Presupuesto: ≤ 5 min. Entorno y orden de ejecución: ver SPEC-027_f5-fleet-support.spec.ts.
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { actor, api, send, sleep, waitFor, eventMsg, uuid, uuidv7 } from "../backend/SPEC-006_ingest-support.spec.ts";
import { schemaErrors } from "../backend/SPEC-019_f4-support.spec.ts";
import { enabled, skipOf, boot, fleetNode, rotate, online, csrMsg, makeCsr, adminMfa, brief, certState, assertNoPrivateKey, FLEET_ENV, type Rig } from "./SPEC-027_f5-fleet-support.spec.ts";

let rig: Rig | undefined;
before(async () => { if (enabled("FE-54")) rig = await boot(); });
after(() => rig?.stop());

const rotationOf = async (admin: ReturnType<typeof adminMfa>, nodeId: string, rotationId: string) => {
  const r = await api(rig!.core, "GET", `/api/v1/nodes/${nodeId}/certificate-rotations/${rotationId}`, admin);
  assert.equal(r.status, 200, brief(r));
  return r.body;
};
const issuedPublishes = (nodeId: string) =>
  rig!.fleet.calls.filter((c) => c.op === "Publish" && c.topic === `tesis-spazia/${FLEET_ENV}/v1/${nodeId}/cert/issued`);
const job = (nodeId: string) => waitFor("el trabajo de rotación", () => rig!.fleet.jobsFor(nodeId)[0], (j) => j !== undefined, 60_000);

/** Hasta que el núcleo entrega el certificado nuevo al nodo. */
async function issueFor(nodeId: string, admin: ReturnType<typeof adminMfa>) {
  const { rotationId } = await rotate(rig!, admin, nodeId);
  const j = await job(nodeId);
  rig!.fleet.setExecution(j.jobId, nodeId, "IN_PROGRESS");
  await send(rig!.queueUrl, [csrMsg(nodeId, rotationId, makeCsr(nodeId))]);
  const sent = await waitFor("el certificado entregado", () => issuedPublishes(nodeId)[0], (c) => c !== undefined, 60_000);
  return { rotationId, job: j, issued: sent.payload };
}

test("FE-54 · el anterior se revoca solo después de que el nodo conecta con el nuevo", { skip: skipOf("FE-54"), timeout: 240_000 }, async () => {
  const { core, fleet, queueUrl } = rig!;
  const node = fleetNode(rig!);
  const admin = adminMfa();
  await online(rig!, node.nodeId);
  const url = `/api/v1/nodes/${node.nodeId}/certificate/rotate`;
  const noTotp = await api(core, "POST", url, actor("admin"));
  assert.equal(noTotp.status, 403, brief(noTotp));
  assert.equal(noTotp.body?.code, "totp_required", brief(noTotp));
  assert.equal((await api(core, "POST", url, actor("operator", [node.spaceId], { mfa: true }))).status, 403);

  const { rotationId, job: j, issued } = await issueFor(node.nodeId, admin);
  assert.equal(schemaErrors("urn:spazia:schema:cert-rotation-job:1", j.document), 0, JSON.stringify(j.document).slice(0, 300));
  assert.deepEqual([j.document.operation, j.document.rotation_id, j.document.subject_cn], ["rotate_certificate", rotationId, node.nodeId]);
  assert.deepEqual(j.targets, [node.nodeId]);
  assert.equal(schemaErrors("urn:spazia:schema:cert-issued:1", issued), 0, "el certificado entregado cumple el esquema");
  const fresh: string = issued.certificate_id;
  assert.equal(issued.rotation_id, rotationId);
  assert.equal(fresh, fleet.issued.find((i) => i.certificateId === fresh)?.certificateId, "el que emitió el aprovisionador");

  const second = await api(core, "POST", url, admin);
  assert.equal(second.status, 409, brief(second));
  assert.equal(second.body?.code, "rotation_in_progress", brief(second));

  await sleep(9_000);
  assert.equal(fleet.revoked(node.certId), false, "sin informe del nodo el anterior no se revoca");
  assert.ok(!fleet.calls.some((c) => c.op.startsWith("Lambda:") && c.op.includes("detach") && c.raw.includes(node.certId)), "ni se separa");
  assert.equal(certState(node.certId), "active:");

  const now = Date.now();
  await send(queueUrl, [{ ...eventMsg({ nodeId: node.nodeId, receivedAtMs: now }, uuidv7(now), "certificate_rotated"), detail: { rotation_id: rotationId, certificate_id: fresh } }]);
  fleet.setExecution(j.jobId, node.nodeId, "SUCCEEDED");
  const done = await waitFor("la rotación completada", () => rotationOf(admin, node.nodeId, rotationId), (r) => r.status === "succeeded", 90_000);
  assert.deepEqual([done.old_certificate_id, done.new_certificate_id], [node.certId, fresh]);
  await waitFor("la revocación del anterior", () => fleet.revoked(node.certId), (v) => v, 60_000);
  assert.equal(certState(node.certId), "revoked:rotated");
  assert.equal(certState(fresh), "active:");
  assert.equal(fleet.revoked(fresh), false);
  const active = await api(core, "GET", `/api/v1/nodes/${node.nodeId}/certificate`, admin);
  assert.equal(active.body?.certificate_id, fresh, brief(active));
  const all = await api(core, "GET", `/api/v1/nodes/${node.nodeId}/certificates`, admin);
  assertNoPrivateKey(rig!, done, active.body, all.body);
});

test("FE-54 · si el nodo no conecta, se revoca el nuevo, el anterior sigue activo y la rotación queda fallida", { skip: skipOf("FE-54"), timeout: 240_000 }, async () => {
  const { fleet } = rig!;
  const node = fleetNode(rig!);
  const admin = adminMfa();
  const { rotationId, job: j, issued } = await issueFor(node.nodeId, admin);
  fleet.setExecution(j.jobId, node.nodeId, "FAILED", { code: "connect_failed" });
  const done = await waitFor("la rotación fallida", () => rotationOf(admin, node.nodeId, rotationId), (r) => r.status === "failed", 90_000);
  assert.ok(done.failure_code, JSON.stringify(done));
  assert.ok(done.finished_at);
  await waitFor("la revocación del nuevo", () => fleet.revoked(issued.certificate_id), (v) => v, 60_000);
  assert.equal(certState(issued.certificate_id), "revoked:rotation_failed");
  assert.equal(certState(node.certId), "active:");
  assert.equal(fleet.revoked(node.certId), false, "el anterior no se toca");
  assertNoPrivateKey(rig!, done);
});

test("FE-54 · una solicitud de firma con otro nombre no se firma", { skip: skipOf("FE-54"), timeout: 240_000 }, async () => {
  const { fleet, queueUrl } = rig!;
  const node = fleetNode(rig!);
  const admin = adminMfa();
  const { rotationId } = await rotate(rig!, admin, node.nodeId);
  await job(node.nodeId);
  await send(queueUrl, [csrMsg(node.nodeId, rotationId, makeCsr(uuid()))]);
  const done = await waitFor("el rechazo", () => rotationOf(admin, node.nodeId, rotationId), (r) => r.status === "failed", 90_000);
  assert.equal(done.failure_code, "csr_invalid", JSON.stringify(done));
  assert.ok(!fleet.calls.some((c) => c.op.startsWith("Lambda:") && c.raw.includes("CERTIFICATE REQUEST") && c.raw.includes(node.nodeId)), "no se pide firma");
  assert.equal(issuedPublishes(node.nodeId).length, 0);
  assert.equal(certState(node.certId), "active:");
  assert.equal(fleet.revoked(node.certId), false);
});
