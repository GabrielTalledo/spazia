// FE-57 · Actualización del agente por etapas con umbral de aborto (SPEC-027 R8, R9, R11, R12; D-07). Escenario protegido: `qa`.
// Intención: la etapa siguiente solo empieza si la anterior termina bien; al fallar el 10 % o más de una etapa el despliegue se
// aborta sin dejar trabajos abiertos; en promoción manual espera al administrador; una ejecución vencida cuenta como falla.
// La reversión del agente en el nodo (R10) se verifica en `edge/`, no aquí.
// Presupuesto: ≤ 4 min. Entorno y orden de ejecución: ver SPEC-027_f5-fleet-support.spec.ts.
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { randomBytes, randomInt, randomUUID } from "node:crypto";
import { actor, api, sleep, waitFor } from "../backend/SPEC-006_ingest-support.spec.ts";
import { enabled, skipOf, boot, fleetNode, online, adminMfa, sql, brief, type Rig, type Job } from "./SPEC-027_f5-fleet-support.spec.ts";

let rig: Rig | undefined;
before(async () => { if (enabled("FE-57")) rig = await boot(); });
after(() => rig?.stop());

type Admin = ReturnType<typeof adminMfa>;
/** Versión del agente aprobada y firmada (la aprobación en sí es FE-64/FE-65 y no se vuelve a probar aquí). */
function approvedAgent(admin: Admin): string {
  const version = `9.${randomInt(1, 100000)}.0`;
  const counter = randomInt(1_000_000, 2_000_000_000);
  const sha = randomBytes(32).toString("hex");
  const manifest = JSON.stringify({ counter, format: "tar.gz", kind: "agent_bundle", min_agent_version: "0.0.0", name: "spazia-node", sha256: sha, size_bytes: 1024, target: "linux-aarch64", version });
  sql(`INSERT INTO agent_release (agent_release_id,version,artifact_key,size_bytes,sha256,min_agent_version,manifest,signature,signature_verified_at,
         artifact_status,artifact_verified_at,counter,status,approved_by,approved_at)
       VALUES ('${randomUUID()}','${version}','models/agent/${version}.tar.gz',1024,'${sha}','0.0.0',decode('${Buffer.from(manifest).toString("hex")}','hex'),
         decode('${"ab".repeat(64)}','hex'),now(),'verified',now(),${counter},'approved','${admin.userId}',now());`);
  return version;
}
async function nodes(n: number): Promise<string[]> {
  const ids: string[] = [];
  for (let i = 0; i < n; i++) { const node = fleetNode(rig!); await online(rig!, node.nodeId); ids.push(node.nodeId); }
  return ids;
}
const get = async (admin: Admin, id: string) => {
  const r = await api(rig!.core, "GET", `/api/v1/agent-deployments/${id}`, admin);
  assert.equal(r.status, 200, brief(r));
  return r.body;
};
const statusOf = (d: any, ids: string[]) => ids.map((i) => d.nodes.find((n: any) => n.node_id === i)?.status);
const jobsOf = (ids: string[]): Job[] => [...rig!.fleet.jobs.values()].filter((j) => j.targets.some((t) => ids.includes(t)));
const openOf = (ids: string[]) => ids.flatMap((i) => rig!.fleet.openJobsFor(i));
const finishAll = (ids: string[], status: string) => {
  for (const id of ids) for (const j of rig!.fleet.jobsFor(id)) rig!.fleet.setExecution(j.jobId, id, status);
};

test("FE-57 · 10 nodos: la etapa 2 empieza solo tras la 1 y una falla en la 2 aborta sin dejar trabajos abiertos", { skip: skipOf("FE-57"), timeout: 300_000 }, async () => {
  const { core, fleet } = rig!;
  const admin = adminMfa();
  const all = await nodes(10);
  const first = all.slice(0, 2), rest = all.slice(2);
  const body = { version: approvedAgent(admin), stages: [first, rest], promotion: "auto" };
  assert.equal((await api(core, "POST", "/api/v1/agent-deployments", actor("operator", [], { mfa: true }), body)).status, 403);
  const made = await api(core, "POST", "/api/v1/agent-deployments", admin, body);
  assert.equal(made.status, 201, brief(made));
  const id = made.body.agent_deployment_id;
  assert.equal(made.body.abort_threshold_pct, 10, brief(made));

  await waitFor("el trabajo de la etapa 1", () => jobsOf(first).length, (n) => n >= 1, 60_000);
  await sleep(6_000);
  assert.equal(jobsOf(rest).length, 0, "la etapa 2 no empieza antes de terminar la 1");
  assert.deepEqual(statusOf(await get(admin, id), first), ["sent", "sent"]);
  finishAll(first, "IN_PROGRESS");
  await waitFor("ejecutando", () => get(admin, id), (d) => statusOf(d, first).every((s) => s === "executing"), 60_000);
  finishAll(first, "SUCCEEDED");

  await waitFor("el trabajo de la etapa 2", () => rest.filter((n) => fleet.jobsFor(n).length > 0).length, (n) => n === rest.length, 90_000);
  finishAll(rest, "IN_PROGRESS");
  fleet.setExecution(fleet.jobsFor(rest[0])[0].jobId, rest[0], "FAILED", { code: "deploy_failed" });
  const done = await waitFor("el aborto", () => get(admin, id), (d) => d.state === "aborted", 90_000);
  assert.equal(done.abort_reason, "failure_ratio");
  await waitFor("sin trabajos abiertos", () => openOf(all).length, (n) => n === 0, 60_000);
  const settled = await waitFor("los estados finales", () => get(admin, id), (d) => statusOf(d, rest.slice(1)).every((s) => s === "aborted"), 60_000);
  assert.deepEqual(statusOf(settled, first), ["active", "active"]);
  assert.equal(statusOf(settled, [rest[0]])[0], "failed");
  assert.equal(settled.stages.find((s: any) => s.stage === 2)?.failed_count, 1);

  const abort = await api(core, "POST", `/api/v1/agent-deployments/${id}/abort`, admin);
  assert.equal(abort.status, 409, brief(abort));
  assert.equal(abort.body?.code, "deployment_finished", brief(abort));
});

test("FE-57 · promoción manual: espera al administrador; una ejecución vencida queda expirada y aborta", { skip: skipOf("FE-57"), timeout: 300_000 }, async () => {
  const { core, fleet } = rig!;
  const admin = adminMfa();
  const [a, b] = await nodes(2);
  const made = await api(core, "POST", "/api/v1/agent-deployments", admin, { version: approvedAgent(admin), stages: [[a], [b]], promotion: "manual" });
  assert.equal(made.status, 201, brief(made));
  const id = made.body.agent_deployment_id;
  const url = `/api/v1/agent-deployments/${id}/promote`;
  const early = await api(core, "POST", url, admin);
  assert.equal(early.status, 409, brief(early));
  assert.equal(early.body?.code, "deployment_not_awaiting", brief(early));

  await waitFor("el trabajo de la etapa 1", () => fleet.jobsFor(a).length, (n) => n >= 1, 60_000);
  finishAll([a], "SUCCEEDED");
  await waitFor("la espera de promoción", () => get(admin, id), (d) => d.state === "awaiting_promotion", 90_000);
  await sleep(6_000);
  assert.equal(fleet.jobsFor(b).length, 0, "sin promoción no hay etapa 2");
  const noTotp = await api(core, "POST", url, actor("admin"));
  assert.equal(noTotp.status, 403, brief(noTotp));
  const go = await api(core, "POST", url, admin);
  assert.equal(go.status, 200, brief(go));
  await waitFor("el trabajo de la etapa 2", () => fleet.jobsFor(b).length, (n) => n >= 1, 60_000);
  finishAll([b], "TIMED_OUT");
  const done = await waitFor("el aborto", () => get(admin, id), (d) => d.state === "aborted", 90_000);
  assert.equal(done.abort_reason, "failure_ratio");
  assert.equal(statusOf(done, [b])[0], "expired");
  assert.equal(openOf([a, b]).length, 0);
});

test("FE-57 · un administrador puede abortar en cualquier momento y no quedan trabajos abiertos", { skip: skipOf("FE-57"), timeout: 200_000 }, async () => {
  const { core, fleet } = rig!;
  const admin = adminMfa();
  const [a, b] = await nodes(2);
  const made = await api(core, "POST", "/api/v1/agent-deployments", admin, { version: approvedAgent(admin), stages: [[a], [b]] });
  assert.equal(made.status, 201, brief(made));
  await waitFor("el trabajo de la etapa 1", () => fleet.jobsFor(a).length, (n) => n >= 1, 60_000);
  const abort = await api(core, "POST", `/api/v1/agent-deployments/${made.body.agent_deployment_id}/abort`, admin);
  assert.equal(abort.status, 200, brief(abort));
  assert.deepEqual([abort.body.state, abort.body.abort_reason], ["aborted", "manual"]);
  await waitFor("sin trabajos abiertos", () => openOf([a, b]).length, (n) => n === 0, 60_000);
  assert.equal(fleet.jobsFor(b).length, 0, "la etapa 2 nunca empieza");
});
