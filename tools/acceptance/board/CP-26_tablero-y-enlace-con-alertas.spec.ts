// CP-26 · Tablero de tareas y enlace con alertas (RF-25, FE-21; SPEC-029 R5, R14; D-24, INV-05, DLT-037).
// Intención: la tarea nace de una alerta y conserva su traza en ambos lados; una alerta no tiene dos tareas abiertas;
// nadie enlaza una alerta fuera de su ámbito. Escenario protegido: lo mantiene `qa`. Orden de ejecución: ver FE-15. ≤ 4 min.
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { seedSite, actor, api, uuid, type Core, type Actor } from "../backend/SPEC-006_ingest-support.spec.ts";
import { enabled, skipOf, boot, sql, num, brief } from "../comms/SPEC-026_f5-comms-support.spec.ts";

let core: Core | undefined;
before(async () => { if (enabled("CP-26")) core = await boot(); });
after(() => core?.stop());

/** Espacio activo con una alerta abierta (regla desactivada para que el evaluador no la toque). */
function siteWithAlert(): { space: string; alert: string } {
  const space = seedSite({ status: "active" }).spaceId;
  const rule = uuid(), alert = uuid();
  sql(`
INSERT INTO alert_rule (alert_rule_id,space_id,source,variable_id,operator,threshold_high,hold_seconds,hysteresis,severity,enabled)
 SELECT '${rule}','${space}','variable',variable_id,'above',30,60,1,'medium',false FROM variable_catalog WHERE code='temperature';
INSERT INTO alert (alert_id,space_id,alert_rule_id,state,severity,opened_at,trigger_value)
 VALUES ('${alert}','${space}','${rule}','open','medium',now() - interval '10 minutes',34);`);
  return { space, alert };
}
const link = (space: string, alert: string) => `/api/v1/spaces/${space}/alerts/${alert}/work-items`;
const linked = (alert: string) => num(`SELECT count(*) FROM work_item WHERE alert_id='${alert}'`);
async function links(who: Actor, space: string, alert: string): Promise<[string, string][]> {
  const r = await api(core!, "GET", link(space, alert), who);
  assert.equal(r.status, 200, brief(r));
  return r.body.map((l: any) => [l.work_item_id, l.status]);
}

test("CP-26 · la tarea creada desde una alerta enlaza ambos lados y admite una sola abierta", { skip: skipOf("CP-26"), timeout: 180_000 }, async () => {
  const { space, alert } = siteWithAlert();
  const op = actor("operator", [space]);
  assert.deepEqual(await links(op, space, alert), [], "alerta sin tarea");

  const first = await api(core!, "POST", link(space, alert), op, {});
  assert.equal(first.status, 201, brief(first));
  const id = first.body.work_item_id;
  assert.ok(id, brief(first));
  const url = `/api/v1/spaces/${space}/work-items/${id}`;
  let d = await api(core!, "GET", url, op);
  assert.equal(d.status, 200, brief(d));
  assert.deepEqual([d.body.status, d.body.origin, d.body.alert?.alert_id, d.body.alert?.status], ["todo", "alert", alert, "open"], brief(d));
  assert.ok(d.body.title?.trim() && d.body.alert.title?.trim(), "título por omisión a partir de la alerta");
  assert.ok(!d.body.title.includes(alert), "el título no muestra identificadores");
  assert.deepEqual(await links(op, space, alert), [[id, "todo"]], "la alerta muestra su tarea");
  const board = await api(core!, "GET", `/api/v1/spaces/${space}/work-items?origin=alert`, op);
  assert.equal(board.status, 200, brief(board));
  assert.deepEqual(board.body.map((w: any) => [w.work_item_id, w.alert_id]), [[id, alert]], "aparece en el tablero con su origen");

  const again = await api(core!, "POST", link(space, alert), op, {});
  assert.equal(again.status, 409, brief(again));
  assert.ok(JSON.stringify(again.body).includes(id), `el 409 referencia la tarea existente: ${brief(again)}`);
  assert.equal(linked(alert), 1);

  const move = (status: string) => api(core!, "PATCH", url, op, { title: d.body.title, status, priority: d.body.priority });
  assert.equal((await move("in_progress")).status, 200);
  assert.deepEqual(await links(op, space, alert), [[id, "in_progress"]], "el estado se refleja en la alerta");
  assert.equal((await api(core!, "POST", link(space, alert), op, {})).status, 409, "en curso sigue contando como abierta");
  assert.equal((await move("done")).status, 200);
  d = await api(core!, "GET", url, op);
  assert.equal(d.body.alert?.alert_id, alert, "la tarea cerrada conserva su alerta");

  const second = await api(core!, "POST", link(space, alert), op, { title: "Revisar de nuevo", priority: "high" });
  assert.equal(second.status, 201, `con la anterior cerrada se admite otra: ${brief(second)}`);
  const states = (await links(op, space, alert)).sort();
  assert.deepEqual(states, [[id, "done"], [second.body.work_item_id, "todo"]].sort(), "la alerta conserva ambas trazas");
});

test("CP-26 · dos creaciones simultáneas desde la misma alerta dejan una sola tarea", { skip: skipOf("CP-26"), timeout: 120_000 }, async () => {
  const { space, alert } = siteWithAlert();
  const op = actor("operator", [space]);
  const both = await Promise.all([api(core!, "POST", link(space, alert), op, {}), api(core!, "POST", link(space, alert), op, {})]);
  assert.deepEqual(both.map((r) => r.status).sort(), [201, 409], both.map(brief).join(" | "));
  assert.equal(linked(alert), 1);
});

test("CP-26 · una alerta de otro espacio no se enlaza ni se consulta (INV-05)", { skip: skipOf("CP-26"), timeout: 120_000 }, async () => {
  const a = siteWithAlert(), b = siteWithAlert();
  const op = actor("operator", [a.space]), both = actor("operator", [a.space, b.space]), person = actor("user");

  for (const [who, why] of [[op, "operador de A"], [both, "operador de A y B"]] as const) {
    assert.equal((await api(core!, "GET", link(a.space, b.alert), who)).status, 404, `consulta cruzada, ${why}`);
    const r = await api(core!, "POST", link(a.space, b.alert), who, {});
    assert.equal(r.status, 404, `alta cruzada, ${why}: ${brief(r)}`);
  }
  for (const [who, space, alert] of [[op, b.space, b.alert], [person, a.space, a.alert]] as const) {
    assert.equal((await api(core!, "GET", link(space, alert), who)).status, 403);
    assert.equal((await api(core!, "POST", link(space, alert), who, {})).status, 403);
  }
  // El alta ordinaria tampoco admite colar la alerta de otro espacio en el cuerpo.
  const smuggled = await api(core!, "POST", `/api/v1/spaces/${a.space}/work-items`, op,
    { title: "Con alerta ajena", status: "todo", priority: "low", alert_id: b.alert });
  assert.ok(smuggled.status >= 400 && smuggled.status < 500, `alerta ajena en el cuerpo: ${brief(smuggled)}`);
  assert.equal(linked(a.alert) + linked(b.alert), 0, "ningún intento escribe");
});
