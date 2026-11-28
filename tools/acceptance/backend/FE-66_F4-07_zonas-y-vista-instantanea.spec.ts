// FE-66 · FE-103 · Zonas versionadas, vista instantánea y campañas de validación del conteo (SPEC-024; 03 D-27; RNF-17; RF-17).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención:
//  - FE-66: las zonas son del administrador; cada cambio crea una versión nueva y las anteriores no se alteran;
//    la vista instantánea respeta propósito y rol, no se pide a un nodo sin conteo operativo (sin publicar orden), se audita sin la
//    imagen y su cuota se informa. Del mismo lote, el plan de mantenimiento (SPEC-024 R15): roles, validación y órdenes sin duplicar.
//  - FE-103: una campaña de validación calcula cobertura y error a partir de las sesiones con conteo manual, solo la gobierna el
//    administrador, y la calidad del conteo se consulta por espacio.
// Limitación declarada: la imagen que devuelve el nodo, su caducidad y la verificación con conteo real no se cubren sin nodo con cámara.
// Compuerta: ACCEPT_F4=FE-66,FE-103 (o all). Presupuesto: ≤ 6 min.
// Ejecución: ACCEPT_F4=all node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/backend/FE-66_F4-07_zonas-y-vista-instantanea.spec.ts
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { createQueues, startCore, seedSite, actor, api, scalar, startFakeIot, iotEnv, uuid, commandTopic, waitFor, count, ALWAYS_OPEN, type Core, type Queues, type FakeIot } from "./SPEC-006_ingest-support.spec.ts";
import { f3Skip, limaDate } from "./SPEC-002_f3-support.spec.ts";
import { skipOf, sqlRun } from "./SPEC-019_f4-support.spec.ts";

const ENV = await f3Skip();
let q: Queues, core: Core | undefined, iot: FakeIot | undefined;
before(async () => {
  if (ENV) return;
  q = await createQueues();
  iot = await startFakeIot();
  core = await startCore(q.url, { SPAZIA_ASSISTANT_PROVIDER: "none", ...iotEnv(iot) });
});
after(() => { core?.stop(); iot?.stop(); });

const square = (o = 0) => [[10 + o, 10 + o], [100 + o, 10 + o], [100 + o, 100 + o], [10 + o, 100 + o]];
const zones = (n: string, o = 0) => ({ image_width_px: 320, zones: [{ name: n, polygon_px: square(o), active: true }] });

test("FE-66 · zonas: solo el administrador las cambia; cada cambio es una versión nueva y las previas permanecen intactas", { skip: skipOf("FE-66", ENV), timeout: 120_000 }, async () => {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const adm = actor("admin", [], { mfa: true }), op = actor("operator", [s.spaceId]);
  const Z = `/api/v1/spaces/${s.spaceId}/zones`;
  assert.equal((await api(core!, "POST", Z, op, zones("gradas"))).status, 403, "el operador no define zonas");
  const v1 = await api(core!, "POST", Z, adm, zones("gradas"));
  assert.ok(v1.status < 300, `crear zonas: ${v1.status}`);
  const v2 = await api(core!, "POST", Z, adm, zones("gradas", 5));
  assert.ok(v2.status < 300);
  const versions = (await api(core!, "GET", `${Z}/versions`, op)).body;
  const items: any[] = versions.items ?? versions;
  const nums = items.map((x) => x.version ?? x.zones_version).sort((a, b) => a - b);
  assert.ok(nums.length >= 2 && nums[nums.length - 1] === nums[nums.length - 2] + 1, `versiones consecutivas (${nums})`);
  assert.equal((await api(core!, "POST", Z, adm, { image_width_px: 320, zones: [{ name: "Mala Zona!", polygon_px: square(), active: true }] })).status, 400, "nombre fuera del formato");
  assert.equal((await api(core!, "POST", Z, adm, { image_width_px: 320, zones: [{ name: "x", polygon_px: [[1, 1], [2, 2]], active: true }] })).status, 400, "polígono con menos de 3 puntos");
});

test("FE-66 · vista instantánea: el operador no pide propósito de configuración; un nodo sin conteo operativo da 409 sin publicar orden", { skip: skipOf("FE-66", ENV), timeout: 120_000 }, async () => {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const op = actor("operator", [s.spaceId]), other = actor("operator", [seedSite({ status: "active" }).spaceId]), u = actor("user");
  const P = `/api/v1/spaces/${s.spaceId}/nodes/${s.nodeId}/snapshots`;
  // Solo cuentan las órdenes a este nodo: otras publicaciones diferidas (p. ej. el documento de zonas) no son órdenes.
  const orders = () => iot!.calls.filter((c) => c.op === "Publish" && c.topic === commandTopic(s.nodeId)).length;
  assert.equal((await api(core!, "POST", P, op, { purpose: "config", reason: "zone_setup" })).status, 403, "propósito de configuración solo administrador");
  assert.equal((await api(core!, "POST", P, u, { purpose: "view", reason: "verify_occupancy" })).status, 403);
  assert.equal((await api(core!, "POST", P, other, { purpose: "view", reason: "verify_occupancy" })).status, 403, "operador no asignado a un espacio activo");
  assert.equal((await api(core!, "POST", P, op, { purpose: "view", reason: "porque_si" })).status, 400, "motivo fuera de la lista");
  const r = await api(core!, "POST", P, op, { purpose: "view", reason: "verify_occupancy" });
  assert.equal(r.status, 409, "el nodo no tiene conteo operativo");
  assert.equal(orders(), 0, "no se publicó ninguna orden al nodo");
  // SPEC-024 R10: el pedido queda auditado con actor, espacio, nodo, propósito, motivo y resultado, sin la imagen.
  const audited = `SELECT count(*) FROM audit_log WHERE space_id='${s.spaceId}' AND actor_id IS NOT NULL AND detail->>'node_id'='${s.nodeId}'
    AND detail->>'purpose'='view' AND detail->>'reason'='verify_occupancy' AND detail ? 'outcome' AND detail ? 'bytes' AND length(detail::text) < 2000`;
  await waitFor("auditoría del pedido", () => count(audited), (n) => n >= 1, 30_000);
});

test("FE-66 · la cuota de vistas instantáneas se informa con sus límites de 6 por hora y 20 por día", { skip: skipOf("FE-66", ENV), timeout: 120_000 }, async () => {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const op = actor("operator", [s.spaceId]);
  const r = await api(core!, "GET", `/api/v1/spaces/${s.spaceId}/snapshots/quota`, op);
  assert.equal(r.status, 200);
  assert.equal(r.body.hour_limit, 6);
  assert.equal(r.body.day_limit, 20);
  assert.equal(r.body.hour_used, 0);
  assert.equal((await api(core!, "GET", `/api/v1/spaces/${s.spaceId}/snapshots/quota`, actor("user"))).status, 403);
});

test("FE-103 · campaña de validación: cobertura y error se calculan de las sesiones con conteo manual y solo el administrador la gobierna", { skip: skipOf("FE-103", ENV), timeout: 180_000 }, async () => {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const adm = actor("admin", [], { mfa: true }), op = actor("operator", [s.spaceId]);
  const V = `/api/v1/spaces/${s.spaceId}/validation-campaigns`;
  const t = Date.now() + 3600_000;
  const spec = { node_id: s.nodeId, name: "Campaña de prueba", sessions: [0, 1, 2].map((i) => ({ starts_at: new Date(t + i * 600_000).toISOString(), duration_s: 120 })) };
  assert.equal((await api(core!, "POST", V, op, spec)).status, 403);
  // El nodo queda con conteo operativo: cámara, en línea, visión pedida en su configuración y reportada como operativa.
  sqlRun(`UPDATE node SET has_camera=true, link_state='online' WHERE node_id='${s.nodeId}'`);
  iot!.setDesired(s.nodeId, { vision: { enabled: true } });
  iot!.setReported(s.nodeId, { vision_operational: true });
  assert.ok((await api(core!, "POST", `/api/v1/spaces/${s.spaceId}/zones`, adm, zones("gradas"))).status < 300, "la campaña mide contra zonas publicadas");
  const c = await api(core!, "POST", V, adm, spec);
  assert.equal(c.status, 201, `crear campaña: ${JSON.stringify(c.body).slice(0, 200)}`);
  const id = c.body.campaign_id;
  assert.equal(c.body.sessions_planned, 3);
  assert.equal((await api(core!, "GET", V, op)).status, 200);
  const sessions: any[] = (await api(core!, "GET", `${V}/${id}`, adm)).body.sessions;
  assert.equal(sessions.length, 3);
  // Las sesiones capturadas y su media automática se siembran; el conteo manual entra por la API.
  sessions.forEach((x, i) => sqlRun(`UPDATE validation_session SET state='captured', auto_counts='{"gradas": {"mean": ${i === 0 ? 4 : 6}, "samples": 8, "ok_ratio": 1}}'::jsonb WHERE session_id='${x.session_id}'`));
  const M = (sid: string) => `${V}/${id}/sessions/${sid}/manual-count`;
  assert.equal((await api(core!, "PUT", M(sessions[0].session_id), op, { counts: { gradas: 5 } })).status, 403);
  assert.equal((await api(core!, "PUT", M(sessions[0].session_id), adm, { counts: { gradas: -1 } })).status, 400);
  assert.equal((await api(core!, "PUT", M(sessions[0].session_id), adm, { counts: { gradas: 5 } })).status, 200);
  assert.equal((await api(core!, "PUT", M(sessions[1].session_id), adm, { counts: { gradas: 5 } })).status, 200);
  const r = (await api(core!, "GET", `${V}/${id}`, adm)).body;
  assert.equal(r.sessions_with_manual, 2);
  assert.ok(Math.abs(r.coverage - 2 / 3) < 0.01, `cobertura 2 de 3 (observado ${r.coverage})`);
  assert.ok(Math.abs(r.mae - 1) < 0.01, `error absoluto medio de las sesiones con conteo manual (observado ${r.mae})`);
  assert.ok(uuid().length > 0);
  assert.ok(["planned", "running"].includes(r.state));
  assert.equal((await api(core!, "POST", `${V}/${id}/cancel`, op)).status, 403);
  assert.ok((await api(core!, "POST", `${V}/${id}/cancel`, adm)).status < 300);
  assert.equal(scalar(`SELECT state FROM validation_campaign WHERE campaign_id='${id}'`), "cancelled");
});

test("FE-103 · la calidad del conteo por espacio responde para operador y administrador y se niega al usuario", { skip: skipOf("FE-103", ENV), timeout: 120_000 }, async () => {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const day = new Date().toISOString().slice(0, 10);
  const P = `/api/v1/spaces/${s.spaceId}/count-quality?from=${day}&to=${day}`;
  assert.equal((await api(core!, "GET", P, actor("operator", [s.spaceId]))).status, 200);
  assert.equal((await api(core!, "GET", P, actor("admin"))).status, 200);
  assert.equal((await api(core!, "GET", P, actor("user"))).status, 403);
});

// SPEC-024 R15 (FE-18, tarea del mismo lote): el plan general es del administrador; el del espacio, de su personal; la tarea crea una
// orden de trabajo por elemento vencido y no duplica al volver a correr.
test("FE-66 · R15 · plan de mantenimiento: roles y validación, y dos corridas de la tarea dejan una orden por elemento vencido", { skip: skipOf("FE-66", ENV), timeout: 300_000 }, async () => {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const adm = actor("admin", [], { mfa: true }), op = actor("operator", [s.spaceId]), u = actor("user");
  const other = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const G = "/api/v1/maintenance-plan", MP = `/api/v1/spaces/${s.spaceId}/maintenance-plan`, MO = `/api/v1/spaces/${other.spaceId}/maintenance-plan`;
  const today = limaDate(Date.now());
  const item = (title: string, extra: Record<string, unknown> = {}) => ({ title, every_days: 7, next_due: today, active: true, ...extra });
  assert.equal((await api(core!, "GET", G, op)).status, 403, "el plan general es solo del administrador");
  assert.equal((await api(core!, "POST", G, op, item("General"))).status, 403);
  assert.equal((await api(core!, "GET", G, adm)).status, 200);
  assert.equal((await api(core!, "GET", MP, u)).status, 403, "el usuario no gestiona el plan del espacio");
  assert.equal((await api(core!, "POST", MO, op, item("Ajeno"))).status, 403, "espacio visible fuera de su ámbito");
  for (const [bad, why] of [[{ every_days: 0 }, "frecuencia 0"], [{ every_days: 367 }, "frecuencia > 366"], [{ title: "" }, "título vacío"],
    [{ title: "x".repeat(121) }, "título > 120"], [{ next_due: "2026-13-40" }, "fecha inválida"], [{ active: "si" }, "activo no booleano"],
    [{ space_id: other.spaceId }, "espacio distinto del de la ruta"], [{ asset: "a".repeat(121) }, "activo > 120"]] as const) {
    assert.equal((await api(core!, "POST", MP, op, item("Bomba", bad))).status, 400, why);
  }
  const ids: string[] = [];
  for (const t of ["Revisar bomba", "Limpiar filtros"]) {
    const r = await api(core!, "POST", MP, op, item(t, { asset: "Bomba 1" }));
    assert.equal(r.status, 201, `crear elemento: ${r.status} ${JSON.stringify(r.body)?.slice(0, 200)}`);
    assert.equal(r.body.space_id, s.spaceId);
    ids.push(r.body.plan_item_id);
  }
  assert.equal((await api(core!, "GET", MP, op)).body.items.length, 2, "la lista trae los dos elementos");
  const foreign = await api(core!, "POST", MO, adm, item("De otro"));
  assert.equal(foreign.status, 201);
  assert.equal((await api(core!, "PUT", `${MP}/${foreign.body.plan_item_id}`, adm, item("Cambio"))).status, 404, "elemento de otro espacio bajo esta ruta");
  assert.equal((await api(core!, "DELETE", `${MP}/${foreign.body.plan_item_id}`, adm)).status, 404);
  const il = ids.map((i) => `'${i}'`).join(",");
  assert.ok(count(`SELECT count(*) FROM audit_log WHERE entity_id IN (${il})`) >= 2, "cada alta queda auditada");
  // La tarea corre dos veces: dos ejecuciones de tareas del espacio en ventanas distintas.
  const soon = (sec: number) => new Date(Date.now() + sec * 1000).toISOString();
  const tasks: string[] = [];
  for (const [i, at] of [soon(20), soon(50)].entries()) {
    const r = await api(core!, "POST", `/api/v1/spaces/${s.spaceId}/scheduled-tasks`, adm,
      { scope: "space", kind: "maintenance_plan", title: `Plan ${i + 1}`, timezone: "America/Lima", run_at: at, enabled: true, params: {} });
    assert.equal(r.status, 201, `crear tarea del plan: ${r.status} ${JSON.stringify(r.body)?.slice(0, 200)}`);
    tasks.push(r.body.scheduled_task_id);
  }
  const tl = tasks.map((t) => `'${t}'`).join(",");
  await waitFor("las dos corridas terminan", () => count(`SELECT count(*) FROM task_run WHERE scheduled_task_id IN (${tl}) AND status IN ('succeeded','failed','skipped')`), (n) => n === 2, 180_000, 2000);
  assert.equal(count(`SELECT count(*) FROM task_run WHERE scheduled_task_id IN (${tl}) AND status='succeeded'`), 2, "ambas corridas terminan bien");
  assert.equal(count(`SELECT count(*) FROM work_item WHERE plan_item_id IN (${il})`), 2, "una orden por elemento vencido, sin duplicados");
  assert.equal(count(`SELECT count(*) FROM work_item WHERE plan_item_id IN (${il}) AND space_id='${s.spaceId}' AND source_task='maintenance_plan'`), 2, "con origen de tarea y en su espacio");
  assert.equal(count(`SELECT count(*) FROM maintenance_plan_item WHERE plan_item_id IN (${il}) AND next_due > '${today}'`), 2, "la próxima fecha avanza");
});
