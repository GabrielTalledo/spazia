// FE-53 · Baja y reasignación de nodos (SPEC-027 R1 a R3; RG-07). Escenario protegido: lo mantiene `qa`.
// Intención: solo un administrador con TOTP da de baja; la baja revoca el certificado, separa la cosa, cierra la asignación,
// no deja trabajos abiertos y saca al nodo de la salud; lo que llegue después se descarta; reasignar conserva la historia.
// Presupuesto: ≤ 4 min. Entorno y orden de ejecución: ver SPEC-027_f5-fleet-support.spec.ts.
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { actor, api, scalar, send, sleep, waitFor, readingsMsg, stat, seedSite, minuteFloor, ALWAYS_OPEN } from "../backend/SPEC-006_ingest-support.spec.ts";
import { enabled, skipOf, boot, fleetNode, rotate, adminMfa, num, brief, certState, type Rig } from "./SPEC-027_f5-fleet-support.spec.ts";

let rig: Rig | undefined;
before(async () => { if (enabled("FE-53")) rig = await boot(); });
after(() => rig?.stop());

const reading = (nodeId: string, minutesAgo: number, value: number) =>
  readingsMsg({ nodeId, receivedAtMs: Date.now() }, { minutes: [[minuteFloor(Date.now()) - minutesAgo * 60_000, stat(value)]] });
const stored = (nodeId: string) => num(`SELECT count(*) FROM reading_minute WHERE node_id='${nodeId}'`);
const health = async (who: ReturnType<typeof adminMfa>) => {
  const r = await api(rig!.core, "GET", "/api/v1/fleet/health", who);
  assert.equal(r.status, 200, brief(r));
  return r.body;
};

test("FE-53 · la baja exige administrador con TOTP y revoca, separa, cierra y excluye", { skip: skipOf("FE-53"), timeout: 240_000 }, async () => {
  const { core, fleet, queueUrl } = rig!;
  const node = fleetNode(rig!);
  const control = fleetNode(rig!);
  const admin = adminMfa();
  await send(queueUrl, [reading(node.nodeId, 10, 18)]);
  await waitFor("la lectura previa", () => stored(node.nodeId), (n) => n === 1, 60_000);

  await rotate(rig!, admin, node.nodeId);
  await waitFor("el trabajo abierto del nodo", () => fleet.openJobsFor(node.nodeId).length, (n) => n >= 1, 60_000);

  const url = `/api/v1/nodes/${node.nodeId}/decommission`;
  const body = { reason: "Equipo retirado del espacio" };
  const noTotp = await api(core, "POST", url, actor("admin"), body);
  assert.equal(noTotp.status, 403, brief(noTotp));
  assert.equal(noTotp.body?.code, "totp_required", brief(noTotp));
  assert.equal((await api(core, "POST", url, actor("operator", [node.spaceId], { mfa: true }), body)).status, 403);
  assert.equal((await api(core, "POST", url, admin, { reason: "" })).status, 400);
  assert.equal(scalar(`SELECT status FROM node WHERE node_id='${node.nodeId}'`), "active");
  const total = (await health(admin)).total;

  const done = await api(core, "POST", url, admin, body);
  assert.equal(done.status, 200, brief(done));
  assert.equal(done.body.status, "retired", brief(done));
  assert.ok(done.body.decommissioned_at, brief(done));
  await waitFor("la revocación en IoT", () => fleet.revoked(node.certId), (v) => v, 60_000);
  assert.equal(certState(node.certId), "revoked:decommissioned");
  assert.equal(num(`SELECT count(*) FROM node_certificate WHERE node_id='${node.nodeId}' AND status <> 'revoked'`), 0);
  await waitFor("la separación de la cosa", () => fleet.calls.some((c) => c.op.startsWith("Lambda:") && c.op.includes("detach") && c.raw.includes(node.nodeId)), (v) => v, 60_000);
  assert.equal(num(`SELECT count(*) FROM node_assignment WHERE node_id='${node.nodeId}' AND upper_inf(valid)`), 0, "asignación cerrada");
  assert.equal(num(`SELECT count(*) FROM node_assignment WHERE node_id='${node.nodeId}'`), 1, "la historia se conserva");
  await waitFor("sin trabajos abiertos", () => fleet.openJobsFor(node.nodeId).length, (n) => n === 0, 60_000);
  assert.equal((await health(admin)).total, total - 1, "un nodo retirado no cuenta en la salud");
  assert.equal(fleet.revoked(control.certId), false, "los demás nodos no se tocan");

  await send(queueUrl, [reading(node.nodeId, 5, 19), reading(control.nodeId, 5, 20)]);
  await waitFor("la lectura del nodo vigente", () => stored(control.nodeId), (n) => n === 1, 60_000);
  await sleep(5_000);
  assert.equal(stored(node.nodeId), 1, "lo que llega de un nodo retirado no se persiste");

  const reassign = await api(core, "PUT", `/api/v1/nodes/${node.nodeId}/assignment`, admin, { space_id: control.spaceId });
  assert.equal(reassign.status, 409, brief(reassign));
  assert.equal(reassign.body?.code, "node_retired", brief(reassign));
  const again = await api(core, "POST", url, admin, body);
  assert.equal(again.status, 409, brief(again));
  assert.equal(again.body?.code, "node_retired", brief(again));
});

test("FE-53 · reasignar un nodo activo cierra la asignación anterior y las lecturas previas siguen en su espacio", { skip: skipOf("FE-53"), timeout: 180_000 }, async () => {
  const { core, queueUrl } = rig!;
  const node = fleetNode(rig!);
  const other = seedSite({ status: "active", openingHours: ALWAYS_OPEN, variables: ["temperature"], assigned: false });
  const admin = adminMfa();
  await send(queueUrl, [reading(node.nodeId, 20, 18)]);
  await waitFor("la lectura previa", () => stored(node.nodeId), (n) => n === 1, 60_000);
  const r = await api(core, "PUT", `/api/v1/nodes/${node.nodeId}/assignment`, admin, { space_id: other.spaceId });
  assert.equal(r.status, 200, brief(r));
  assert.equal(num(`SELECT count(*) FROM node_assignment WHERE node_id='${node.nodeId}' AND space_id='${node.spaceId}' AND NOT upper_inf(valid)`), 1);
  assert.equal(num(`SELECT count(*) FROM node_assignment WHERE node_id='${node.nodeId}' AND space_id='${other.spaceId}' AND upper_inf(valid)`), 1);
  assert.equal(num(`SELECT count(*) FROM reading_minute WHERE node_id='${node.nodeId}' AND space_id='${node.spaceId}'`), 1);
});
