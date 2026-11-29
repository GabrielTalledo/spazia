// FE-62 · Sesión de mantenimiento en la nube (SPEC-030 R8, R9, R12; ADR-0025; INV-06, INV-08; SD-14).
// Escenario protegido: lo escribe y mantiene `qa` desde la especificación y los contratos.
// Compuerta: ACCEPT_F5=FE-62 (o all). Presupuesto: ≤ 8 min.
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { seedSite, actor, api, send, waitFor, scalar, ackMsg, heartbeatMsg, presenceMsg, commandTopic, uuidv7, iso, ALWAYS_OPEN, type Actor, type Site } from "../backend/SPEC-006_ingest-support.spec.ts";
import { schemaErrors } from "../backend/SPEC-019_f4-support.spec.ts";
import { skipOf, enabled, boot, sql, num, brief, adminMfa, auditRows, GHOST, type Rig } from "./SPEC-030_n4-support.spec.ts";

const SKIP = skipOf("FE-62");
let rig: Rig;
before(async () => { if (enabled("FE-62")) rig = await boot(); });
after(() => rig?.stop());

async function node(): Promise<Site> {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN, variables: ["temperature"] });
  const r = { nodeId: s.nodeId, receivedAtMs: Date.now() };
  await send(rig.queueUrl, [presenceMsg(r, "connected"), heartbeatMsg(r)]);
  await waitFor("el nodo visto en línea", () => scalar(`SELECT coalesce(last_seen_at::text,'') FROM node WHERE node_id='${s.nodeId}'`), (v) => v !== "", 60_000);
  return s;
}
const open = (who: Actor | null, nodeId: string, reason = "Revisar caídas del enlace del nodo") =>
  api(rig.core, "POST", `/api/v1/nodes/${nodeId}/maintenance-sessions`, who, { reason });
const runCmd = (who: Actor, sid: string, body: unknown) => api(rig.core, "POST", `/api/v1/maintenance-sessions/${sid}/commands`, who, body);
const session = (who: Actor, sid: string) => api(rig.core, "GET", `/api/v1/maintenance-sessions/${sid}`, who);
const close = (who: Actor, sid: string) => api(rig.core, "POST", `/api/v1/maintenance-sessions/${sid}/close`, who, {});
const published = (nodeId: string) => rig.iot.calls.filter((c) => c.op === "Publish" && c.topic === commandTopic(nodeId));
const publication = (nodeId: string, commandId: string) =>
  waitFor(`la publicación de la orden ${commandId}`, () => published(nodeId).find((c) => c.payload?.command_id === commandId), (c) => !!c, 30_000, 500);
const pause = (ms: number) => new Promise((r) => setTimeout(r, ms));

test("FE-62 · R8, R12, INV-06 · solo el administrador abre, con motivo, una por nodo y 30 minutos", { skip: SKIP, timeout: 180_000 }, async () => {
  const s = await node(), adm = adminMfa(), op = actor("operator", [s.spaceId]), reason = "Revisar lecturas erraticas del sensor";
  assert.equal((await open(null, s.nodeId)).status, 401, "anónimo");
  assert.equal((await open(actor("user"), s.nodeId)).status, 403, "usuario");
  assert.equal((await open(op, s.nodeId)).status, 403, "operador del propio espacio");
  assert.equal((await open(adm, s.nodeId, "corto")).status, 400, "motivo de menos de 10 caracteres");
  assert.equal((await open(adm, s.nodeId, "x".repeat(201))).status, 400, "motivo de más de 200 caracteres");
  assert.equal((await open(adm, GHOST)).status, 404, "nodo inexistente");
  assert.equal(num(`SELECT count(*) FROM maintenance_session WHERE node_id='${s.nodeId}'`), 0, "los rechazos no crean sesiones");
  const r = await open(adm, s.nodeId, reason);
  assert.equal(r.status, 201, brief(r));
  const b = r.body;
  assert.equal(b.state, "open");
  assert.equal(b.node.node_id, s.nodeId);
  assert.equal(b.space.space_id, s.spaceId, "el espacio lo pone el servidor");
  assert.equal(b.commands_used, 0);
  assert.equal(b.commands_max, 30);
  const span = (Date.parse(b.expires_at) - Date.parse(b.opened_at)) / 1000;
  assert.ok(Math.abs(span - 1800) <= 2, `vigencia de 30 min; observado ${span} s`);
  assert.equal((await open(adm, s.nodeId)).status, 409, "segunda sesión abierta del mismo nodo");
  const sid = b.session_id;
  assert.equal((await session(op, sid)).status, 403);
  assert.equal((await runCmd(op, sid, { type: "diag_system_status" })).status, 403);
  assert.equal((await close(op, sid)).status, 403);
  assert.equal((await api(rig.core, "GET", `/api/v1/nodes/${s.nodeId}/maintenance-sessions`, op)).status, 403);
  const list = await api(rig.core, "GET", `/api/v1/nodes/${s.nodeId}/maintenance-sessions`, adm);
  assert.deepEqual(list.body.items.map((x: any) => x.session_id), [sid]);
  assert.ok(auditRows([s.nodeId, reason], adm.userId) >= 1, "la apertura queda auditada con actor, nodo y motivo");

  const gone = await node();
  sql(`UPDATE node SET status='retired', decommissioned_at=now() WHERE node_id='${gone.nodeId}';`);
  assert.equal((await open(adm, gone.nodeId)).status, 409, "nodo dado de baja");
});

test("FE-62 · R9 · fuera de la lista cerrada o del esquema: 400 y nada sale hacia el nodo", { skip: SKIP, timeout: 180_000 }, async () => {
  const s = await node(), adm = adminMfa();
  const sid = (await open(adm, s.nodeId)).body.session_id;
  const sent = published(s.nodeId).length, rows = num(`SELECT count(*) FROM command WHERE node_id='${s.nodeId}'`);
  const bad: [string, unknown][] = [
    ["tipo shell", { type: "shell" }],
    ["params.command", { type: "diag_system_status", params: { command: "id" } }],
    ["campo extra", { type: "diag_system_status", extra: "x" }],
    ["orden de la consola de flota", { type: "update_agent" }],
    ["captura de imagen", { type: "capture_snapshot", params: { max_width_px: 320 } }],
    ["más de 100 líneas", { type: "diag_tail_logs", params: { service: "agent", lines: 101, level: "error" } }],
    ["servicio fuera del enum", { type: "diag_tail_logs", params: { service: "sshd", lines: 5, level: "error" } }],
    ["ruta de archivo", { type: "diag_tail_logs", params: { service: "agent", lines: 5, level: "error", path: "/etc/shadow" } }],
    ["parámetro obligatorio ausente", { type: "diag_service_status", params: {} }],
    ["cámara como variable", { type: "diag_sensor_read", params: { variable: "camera" } }],
    ["argumento en reinicio", { type: "restart_service", params: { command: "reboot" } }],
  ];
  for (const [name, body] of bad) {
    const r = await runCmd(adm, sid, body);
    assert.equal(r.status, 400, `${name}: ${brief(r)}`);
  }
  await pause(4000);
  assert.equal(published(s.nodeId).length, sent, "ninguna publicación al nodo");
  assert.equal(num(`SELECT count(*) FROM command WHERE node_id='${s.nodeId}'`), rows, "ninguna orden en cola");
  assert.equal((await session(adm, sid)).body.commands_used, 0, "los rechazos no consumen el tope");
});

test("FE-62 · R9, R12, INV-06 · la orden viaja con la sesión, el resultado vuelve en el acuse y el cierre corta", { skip: SKIP, timeout: 300_000 }, async () => {
  const s = await node(), other = await node(), adm = adminMfa();
  const opened = (await open(adm, s.nodeId)).body, sid = opened.session_id;
  const r = await runCmd(adm, sid, { type: "diag_system_status" });
  assert.equal(r.status, 202, brief(r));
  assert.equal(r.body.type, "diag_system_status");
  const id = r.body.command_id;
  const msg = (await publication(s.nodeId, id))!.payload;
  assert.equal(schemaErrors("urn:spazia:schema:command:1", msg), 0, `command.v1: ${JSON.stringify(msg).slice(0, 300)}`);
  assert.equal(msg.params.session_id, sid);
  assert.equal(Math.floor(Date.parse(msg.params.session_expires_at) / 1000), Math.floor(Date.parse(opened.expires_at) / 1000), "vencimiento de la sesión, no otro");
  assert.equal((Date.parse(msg.expires_at) - Date.parse(msg.issued_at)) / 1000, 60, "validez de la clase diagnostic");
  assert.equal(published(other.nodeId).length, 0, "ningún otro nodo recibe la orden");

  const result = { type: "diag_system_status", collected_at: iso(Date.now()), truncated: false,
    data: { uptime_s: 4321, load_1m: 0.5, memory_used_pct: 41, disk_used_pct: 33, cpu_temp_c: 52, agent_version: "1.0.0", model_version: null } };
  const rule = () => ({ nodeId: s.nodeId, receivedAtMs: Date.now() });
  await send(rig.queueUrl, [ackMsg(rule(), id, "received", { msgId: uuidv7() }), ackMsg(rule(), id, "executing", { msgId: uuidv7() })]);
  await pause(2000);
  const done = { ...ackMsg(rule(), id, "succeeded", { msgId: uuidv7() }), result };
  // Lo que emite el nodo, sin los campos que añade la regla de IoT (node_id, kind, received_at; prohibidos por envelope.v1).
  const { node_id: _n, kind: _k, received_at: _r, ...emitted } = done;
  assert.equal(schemaErrors("urn:spazia:schema:ack:1", emitted), 0, "el acuse de apoyo cumple ack.v1");
  await send(rig.queueUrl, [done]);
  const got = await waitFor("el resultado del diagnóstico", async () => (await api(rig.core, "GET", `/api/v1/maintenance-sessions/${sid}/commands`, adm)).body,
    (l: any) => Array.isArray(l) && l.some((c) => c.command_id === id && c.state === "succeeded" && c.result), 60_000);
  const cmd = got.find((c: any) => c.command_id === id);
  assert.deepEqual(cmd.result.data, result.data);
  assert.ok(cmd.acked_at, "hora del acuse");

  const rs = await runCmd(adm, sid, { type: "restart_service" });
  assert.equal(rs.status, 202, brief(rs));
  const rmsg = (await publication(s.nodeId, rs.body.command_id))!.payload;
  assert.equal(schemaErrors("urn:spazia:schema:command:1", rmsg), 0, `reinicio dentro de la sesión: ${JSON.stringify(rmsg).slice(0, 300)}`);
  assert.equal(rmsg.params.session_id, sid);
  assert.equal(rmsg.params.service, "agent", "reinicia el agente (único servicio que el nodo reinicia)");
  assert.equal((await session(adm, sid)).body.commands_used, 2);
  for (const type of ["diag_system_status", "restart_service"]) assert.ok(auditRows([s.nodeId, type]) >= 1, `auditoría del comando ${type}`);

  const before = auditRows([sid]) + auditRows([s.nodeId]);
  const c = await close(adm, sid);
  assert.equal(c.status, 200, brief(c));
  assert.equal(c.body.state, "closed");
  assert.ok(c.body.closed_at);
  assert.ok(auditRows([sid]) + auditRows([s.nodeId]) > before, "el cierre queda auditado");
  const sent = published(s.nodeId).filter((p) => ![id, rs.body.command_id].includes(p.payload?.command_id)).length;
  assert.equal((await runCmd(adm, sid, { type: "diag_clock" })).status, 409, "sesión cerrada");
  assert.equal((await close(adm, sid)).status, 409, "ya cerrada");
  await pause(3000);
  assert.equal(published(s.nodeId).filter((p) => ![id, rs.body.command_id].includes(p.payload?.command_id)).length, sent, "nada sale tras cerrar");
  assert.equal((await open(adm, s.nodeId)).status, 201, "tras cerrar se puede abrir otra");
});

test("FE-62 · R9, R12 · tope de 30 órdenes y vencimiento a los 30 min 1 s", { skip: SKIP, timeout: 240_000 }, async () => {
  const s = await node(), adm = adminMfa();
  const sid = (await open(adm, s.nodeId)).body.session_id;
  sql(`UPDATE maintenance_session SET commands_used=30 WHERE session_id='${sid}';`);
  const over = await runCmd(adm, sid, { type: "diag_clock" });
  assert.equal(over.status, 422, `orden 31: ${brief(over)}`);
  assert.equal(published(s.nodeId).length, 0, "la orden 31 no sale");
  const expiryRows = () => auditRows([sid, "expir"]) + auditRows([s.nodeId, "expir"]) + auditRows([sid, "venc"]) + auditRows([s.nodeId, "venc"]);
  const before = expiryRows();
  // Reloj adelantado: la apertura queda 30 min 1 s en el pasado.
  sql(`UPDATE maintenance_session SET commands_used=0, opened_at=now() - interval '30 minutes 1 second', expires_at=now() - interval '1 second' WHERE session_id='${sid}';`);
  const late = await runCmd(adm, sid, { type: "diag_clock" });
  assert.equal(late.status, 409, `orden tras vencer: ${brief(late)}`);
  assert.equal(published(s.nodeId).length, 0, "nada sale tras vencer");
  await waitFor("la sesión marcada expired en la base", () => scalar(`SELECT state FROM maintenance_session WHERE session_id='${sid}'`), (v) => v === "expired", 90_000, 3000);
  assert.equal((await session(adm, sid)).body.state, "expired");
  await waitFor("la fila de auditoría del vencimiento", expiryRows, (n) => n > before, 30_000, 3000);
  assert.equal((await close(adm, sid)).status, 409, "cerrar una vencida");
  assert.equal((await open(adm, s.nodeId)).status, 201, "tras vencer se puede abrir otra");
});
