// FE-15 · Tablero de tareas: ámbito por espacio y ciclo de estados (SPEC-029 R1 a R4, R14; INV-05, DLT-017, DLT-019, DLT-037).
// Escenario protegido: lo mantiene `qa`. Caja negra sobre el núcleo real (apoyo: ../comms/SPEC-026_f5-comms-support.spec.ts).
//   ACCEPT_F5=FE-15,CP-26 node --experimental-strip-types --test --test-concurrency=1 \
//     tools/acceptance/board/FE-15_tablero-ambito-y-estados.spec.ts tools/acceptance/board/CP-26_tablero-y-enlace-con-alertas.spec.ts
// Entorno: el del apoyo común (Compose con base nueva, SQS emulada, JDK 21). Presupuesto: ≤ 5 min.
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { seedSite, actor, api, scalar, type Core, type Actor } from "../backend/SPEC-006_ingest-support.spec.ts";
import { enabled, skipOf, boot, num, brief } from "../comms/SPEC-026_f5-comms-support.spec.ts";

let core: Core | undefined;
before(async () => { if (enabled("FE-15")) core = await boot(); });
after(() => core?.stop());

const base = (space: string) => `/api/v1/spaces/${space}/work-items`;
const site = (status: "draft" | "active" = "active") => seedSite({ status }).spaceId;
const body = (title: string, extra: Record<string, unknown> = {}) => ({ title, status: "todo", priority: "medium", ...extra });
async function create(who: Actor, space: string, title: string, extra: Record<string, unknown> = {}): Promise<string> {
  const r = await api(core!, "POST", base(space), who, body(title, extra));
  assert.equal(r.status, 201, `crear «${title}»: ${brief(r)}`);
  assert.ok(r.body.work_item_id, brief(r));
  return r.body.work_item_id;
}
const rows = (space: string) => num(`SELECT count(*) FROM work_item WHERE space_id='${space}'`);
const ids = (list: any[]) => list.map((w) => w.work_item_id);
async function column(who: Actor, space: string, state: string): Promise<string[]> {
  const r = await api(core!, "GET", `${base(space)}?state=${state}`, who);
  assert.equal(r.status, 200, brief(r));
  return ids(r.body);
}

test("FE-15 · matriz de ámbito: operador solo en sus espacios, administrador en todos, usuario sin acceso", { skip: skipOf("FE-15"), timeout: 180_000 }, async () => {
  const a = site(), b = site(), hidden = site("draft");
  const opA = actor("operator", [a]), opB = actor("operator", [b]);
  const admin = actor("admin", [], { mfa: true }), person = actor("user");
  const inA = await create(opA, a, "Revisar luminarias");
  const inB = await create(opB, b, "Pintar líneas");

  assert.equal((await api(core!, "GET", base(a), null)).status, 401, "sin sesión");
  for (const [who, space, why] of [[opA, b, "operador de A en B"], [person, a, "usuario en un espacio visible"]] as const) {
    assert.equal((await api(core!, "GET", base(space), who)).status, 403, `lista: ${why}`);
    assert.equal((await api(core!, "POST", base(space), who, body("No debe entrar"))).status, 403, `alta: ${why}`);
  }
  for (const suffix of ["", "/comments", "/events", "/checks"]) {
    const url = `${base(b)}/${inB}${suffix}`;
    assert.equal((await api(core!, "GET", url, opA)).status, 403, `operador de A lee ${suffix || "la ficha"} de B`);
    assert.equal((await api(core!, "GET", url, person)).status, 403, `usuario lee ${suffix || "la ficha"}`);
    const crossed = await api(core!, "GET", `${base(a)}/${inB}${suffix}`, opA);
    assert.equal(crossed.status, 404, `tarea de B bajo la ruta de A${suffix}: ${brief(crossed)}`);
  }
  assert.equal((await api(core!, "PATCH", `${base(b)}/${inB}`, opA, body("Cambio ajeno"))).status, 403);
  assert.equal((await api(core!, "PATCH", `${base(a)}/${inB}`, opA, body("Cambio ajeno"))).status, 404);
  assert.equal((await api(core!, "POST", `${base(a)}/${inB}/comments`, opA, { body: "ajeno" })).status, 404);
  assert.equal((await api(core!, "POST", `${base(b)}/${inB}/comments`, opA, { body: "ajeno" })).status, 403);
  assert.equal((await api(core!, "GET", base(hidden), opA)).status, 404, "espacio no visible");
  assert.equal(rows(a), 1);
  assert.equal(rows(b), 1, "los intentos rechazados no escriben");
  assert.equal(scalar(`SELECT title FROM work_item WHERE work_item_id='${inB}'`), "Pintar líneas");
  assert.equal(num(`SELECT count(*) FROM work_item_comment WHERE work_item_id='${inB}'`), 0);

  const mine = await api(core!, "GET", "/api/v1/work-items?limit=200", opA);
  assert.equal(mine.status, 200, brief(mine));
  assert.deepEqual(ids(mine.body.items), [inA], "el tablero global del operador trae solo sus espacios");
  const forced = await api(core!, "GET", `/api/v1/work-items?space_id=${b}`, opA);
  assert.ok(forced.status === 403 || (forced.status === 200 && forced.body.items.length === 0), `filtrar por un espacio ajeno no revela tareas: ${brief(forced)}`);
  const all = await api(core!, "GET", `/api/v1/work-items?space_id=${a}&space_id=${b}`, admin);
  assert.equal(all.status, 200, brief(all));
  assert.deepEqual(ids(all.body.items).sort(), [inA, inB].sort(), "el administrador ve todos los espacios");
  assert.equal((await api(core!, "GET", "/api/v1/work-items", person)).status, 403);
  assert.equal((await api(core!, "PATCH", `${base(b)}/${inB}`, admin, body("Pintar líneas", { status: "in_progress" }))).status, 200);
});

test("FE-15 · responsable válido, tres columnas, historial, comentarios y auditoría", { skip: skipOf("FE-15"), timeout: 180_000 }, async () => {
  const a = site(), b = site();
  const op = actor("operator", [a]), mate = actor("operator", [a]), outsider = actor("operator", [b]);
  const admin = actor("admin", [], { mfa: true }), person = actor("user");

  for (const [who, why] of [[outsider, "operador de otro espacio"], [person, "usuario"]] as const) {
    const r = await api(core!, "POST", base(a), op, body("Con responsable ajeno", { assignee_id: who.userId }));
    assert.equal(r.status, 422, `${why}: ${brief(r)}`);
  }
  assert.equal(rows(a), 0);
  await create(op, a, "A cargo de la administración", { assignee_id: admin.userId });

  const id = await create(op, a, "Cambiar la red", { priority: "high", due_on: "2027-01-15" });
  const url = `${base(a)}/${id}`;
  const full = (status: string) => body("Cambiar la red", { status, priority: "high", due_on: "2027-01-15", assignee_id: mate.userId });
  assert.equal((await api(core!, "PATCH", url, op, { ...full("todo"), assignee_id: outsider.userId })).status, 422, "reasignar fuera del espacio");

  const assigned = await api(core!, "PATCH", url, op, full("todo"));
  assert.equal(assigned.status, 200, brief(assigned));
  assert.ok((await column(op, a, "todo")).includes(id));
  const only = await api(core!, "GET", "/api/v1/work-items?mine=true", mate);
  assert.equal(only.status, 200, brief(only));
  assert.deepEqual(ids(only.body.items), [id], "«mis tareas» trae solo las asignadas a quien pregunta");

  assert.equal((await api(core!, "PATCH", url, op, full("in_progress"))).status, 200);
  assert.ok((await column(op, a, "in_progress")).includes(id), "aparece en «En curso»");
  assert.ok(!(await column(op, a, "todo")).includes(id), "y deja «Por hacer»");
  let d = await api(core!, "GET", url, op);
  assert.equal(d.status, 200, brief(d));
  assert.deepEqual([d.body.status, d.body.priority, d.body.due_on, d.body.assignee?.app_user_id, d.body.origin], ["in_progress", "high", "2027-01-15", mate.userId, "manual"]);
  assert.ok(d.body.assignee.display_name, brief(d));

  for (const [who, text] of [[op, "Falta comprar la red"], [mate, "Comprada"]] as const) {
    const c = await api(core!, "POST", `${url}/comments`, who, { body: text });
    assert.equal(c.status, 201, brief(c));
    assert.equal(c.body.author.app_user_id, who.userId);
    assert.ok(c.body.created_at, brief(c));
  }
  for (const bad of ["", "x".repeat(1001)]) {
    const r = await api(core!, "POST", `${url}/comments`, op, { body: bad });
    assert.ok(r.status === 400 || r.status === 422, `comentario de ${bad.length} caracteres: ${brief(r)}`);
  }
  const comments = await api(core!, "GET", `${url}/comments`, op);
  assert.equal(comments.status, 200, brief(comments));
  assert.deepEqual(comments.body.items.map((c: any) => [c.body, c.author.app_user_id]),
    [["Falta comprar la red", op.userId], ["Comprada", mate.userId]], "orden cronológico con autor");

  assert.equal((await api(core!, "PATCH", url, mate, full("done"))).status, 200);
  assert.ok((await column(op, a, "done")).includes(id));
  d = await api(core!, "GET", url, op);
  assert.equal(d.body.status, "done", brief(d));
  assert.ok(d.body.closed_at, "al cerrar queda la fecha de cierre");

  const events = await api(core!, "GET", `${url}/events`, op);
  assert.equal(events.status, 200, brief(events));
  const moves = events.body.items.filter((e: any) => e.kind === "status_changed")
    .sort((x: any, y: any) => Date.parse(x.created_at) - Date.parse(y.created_at));
  assert.deepEqual(moves.map((e: any) => [e.from, e.to, e.actor?.app_user_id]),
    [["todo", "in_progress", op.userId], ["in_progress", "done", mate.userId]], "cada cambio de estado deja historial con autor");
  assert.equal(events.body.items.filter((e: any) => e.kind === "created").length, 1, "el alta figura en el historial");
  assert.ok(events.body.items.some((e: any) => e.kind === "assignee_changed" && e.actor?.app_user_id === op.userId), "la reasignación figura");
  assert.ok(num(`SELECT count(*) FROM audit_log WHERE entity_id='${id}'`) >= 3, "y en auditoría");

  const locked = await api(core!, "PATCH", url, op, { ...full("done"), title: "Retocar cerrada" });
  assert.equal(locked.status, 409, `una tarea cerrada no se edita: ${brief(locked)}`);
  assert.equal(scalar(`SELECT title FROM work_item WHERE work_item_id='${id}'`), "Cambiar la red");
  const reopened = await api(core!, "PATCH", url, op, full("in_progress"));
  assert.equal(reopened.status, 200, `se puede reabrir: ${brief(reopened)}`);
  assert.equal(num(`SELECT count(*) FROM work_item WHERE work_item_id='${id}' AND status='in_progress' AND closed_at IS NULL`), 1);
});
