// INV-06 · El nodo y el espacio de cada mensaje los decide el servidor (SPEC-006 R18, R47; 03 D-05 L554; 03 L2095 y L2101).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención: el node_id sale del tópico (la regla), el espacio de node_assignment; un space_id del cuerpo se ignora, un nodo
// desconocido, retirado o sin asignación se rechaza con su motivo y ningún rechazo escribe telemetría.
// Ejecución: node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/backend/INV-06_espacio-del-servidor.spec.ts
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { createQueues, startCore, seedSite, send, waitFor, queueTotal, readingsMsg, stat, minuteFloor, sleep, run, uuid, count, minuteRows, type Queues, type Core } from "./SPEC-006_ingest-support.spec.ts";

let q: Queues, core: Core;
before(async () => { q = await createQueues(); core = await startCore(q.url); });
after(() => core?.stop());

const ts0 = () => minuteFloor(Date.now()) - 600000;

test("INV-06 · R18 · un space_id ajeno en el cuerpo se ignora y la fila queda en el espacio de la asignación", async () => {
  const mine = seedSite(), victim = seedSite();
  const t = Date.now();
  await send(q.url, [readingsMsg({ nodeId: mine.nodeId, receivedAtMs: t }, { minutes: [[ts0(), stat(21)]], extra: { space_id: victim.spaceId } })]);
  await waitFor("fila en el espacio asignado", () => minuteRows(mine), (n) => n === 1, 90_000);
  await waitFor("cola vacía", () => queueTotal(q.url), (n) => n === 0, 60_000);
  assert.equal(minuteRows(victim), 0, "el espacio declarado en el cuerpo no recibió nada");
});

test("INV-06 · R18/AP-08 · el espacio sale de la asignación vigente en el instante del mensaje, también tras un traslado", async () => {
  const a = uuid(), b = uuid(), n = uuid();
  const sp = (id: string) => `INSERT INTO space (space_id,name,slug,kind,capacity,timezone,opening_hours,color,boundary_version,occupancy_low,occupancy_high,occupancy_hysteresis,public_data_enabled,status,created_at,updated_at)
    VALUES ('${id}','acc ${id.slice(0, 8)}','q${id.replace(/-/g, "").slice(0, 12)}','court',10,'America/Lima','{}','#336699',0,0.40,0.80,0.05,false,'draft',now(),now());
    INSERT INTO space_variable (space_id,variable_id,enabled,thresholds,created_at) SELECT '${id}', variable_id, true, '{}', now() FROM variable_catalog WHERE code='temperature';`;
  const r = run(`${sp(a)}${sp(b)}
    INSERT INTO node (node_id,thing_name,hardware_model,has_camera,is_emulated,status,agent_version,config_version,created_at,updated_at) VALUES ('${n}','${n}','acc-model',false,true,'active','0.0.0',1,now(),now());
    INSERT INTO node_assignment (node_assignment_id,node_id,space_id,valid,created_at) VALUES ('${uuid()}','${n}','${a}',tstzrange(now() - interval '30 days', now() - interval '2 hours'),now());
    INSERT INTO node_assignment (node_assignment_id,node_id,space_id,valid,created_at) VALUES ('${uuid()}','${n}','${b}',tstzrange(now() - interval '2 hours', NULL),now());`);
  assert.equal(r.status, 0, r.err.split("\n")[0]);
  const now = Date.now();
  const before = { nodeId: n, receivedAtMs: now - 5 * 3600000 }, after = { nodeId: n, receivedAtMs: now - 3600000 };
  await send(q.url, [
    readingsMsg(before, { minutes: [[minuteFloor(before.receivedAtMs) - 600000, stat(20)]] }),
    readingsMsg(after, { minutes: [[minuteFloor(after.receivedAtMs) - 600000, stat(22)]] }),
  ]);
  await waitFor("dos filas", () => count(`SELECT count(*) FROM reading_minute WHERE space_id IN ('${a}','${b}')`), (c) => c === 2, 90_000);
  assert.equal(count(`SELECT count(*) FROM reading_minute WHERE space_id='${a}'`), 1, "el mensaje anterior al traslado va al espacio anterior");
  assert.equal(count(`SELECT count(*) FROM reading_minute WHERE space_id='${b}'`), 1, "el posterior, al nuevo");
});

test("INV-06 · R18/R47 · nodo inexistente, retirado o sin asignación: rechazo con motivo, sin telemetría y sin frenar al válido", async () => {
  const good = seedSite(), retired = seedSite(), loose = seedSite({ assigned: false });
  assert.equal(run(`UPDATE node SET status='retired' WHERE node_id='${retired.nodeId}'`).status, 0);
  const ghost = uuid();
  const t = Date.now();
  const msg = (nodeId: string) => readingsMsg({ nodeId, receivedAtMs: t }, { minutes: [[ts0(), stat(19)]] });
  const [mGhost, mRetired, mLoose, mGood] = [msg(ghost), msg(retired.nodeId), msg(loose.nodeId), msg(good.nodeId)];
  await send(q.url, [mGhost, mRetired, mLoose, mGood]);
  await waitFor("el válido se guarda", () => minuteRows(good), (n) => n === 1, 90_000);
  await waitFor("cola vacía", () => queueTotal(q.url), (n) => n === 0, 90_000);
  await sleep(75_000);                                              // lo rechazado no reaparece tras la visibilidad (60 s)
  assert.equal(await queueTotal(q.url), 0, "ningún rechazado reapareció");
  assert.equal(await queueTotal(q.dlqUrl), 0, "ningún rechazado llegó a fallidos");
  assert.equal(count(`SELECT count(*) FROM reading_minute WHERE msg_id IN ('${mGhost.msg_id}','${mRetired.msg_id}','${mLoose.msg_id}')`), 0, "los rechazados no escriben telemetría");
  assert.equal(minuteRows(retired) + minuteRows(loose), 0);
  const log = core.log();
  for (const [reason, m] of [["unknown_node", mGhost], ["unknown_node", mRetired], ["unassigned_node", mLoose]] as const) {
    assert.match(log, new RegExp(reason), `el registro nombra el motivo ${reason}`);
    assert.ok(log.includes(m.msg_id), `el registro lleva el msg_id de ${reason}`);
  }
});
