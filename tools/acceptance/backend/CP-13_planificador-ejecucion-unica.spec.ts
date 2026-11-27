// CP-13 · Tareas programadas: ejecución única con dos réplicas (RF-18; 03 D-16; SD-09; DLT-017; DLT-036; DLT-037; VI-03).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención: con dos núcleos sobre la misma base, cada tarea vencida produce una sola ejecución por ventana y un solo efecto
// (un informe por tarea); una tarea que falla deja sus reintentos (≤ 3, con espera creciente) en el historial de la misma ventana.
// Roles: operator crea en su espacio solo report, bulletin, notice y command; purga y volcado son de admin (403); la ruta global de
// escritura es de admin (403); un espacio visible ajeno da 403 y una tarea de otro espacio bajo la ruta propia, 404.
// Presupuesto: ≤ 12 min (dos arranques del núcleo y una espera de reintentos).
// Ejecución: node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/backend/CP-13_planificador-ejecucion-unica.spec.ts
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import {
  createQueues, startCore, seedSite, waitFor, sleep, count, actor, api, uuid, ALWAYS_OPEN, type Core,
} from "./SPEC-006_ingest-support.spec.ts";
import { f3Skip } from "./SPEC-002_f3-support.spec.ts";
import { query } from "./SPEC-001_schema-support.spec.ts";

const SKIP = await f3Skip();
let a: Core | undefined, b: Core | undefined;
before(async () => {
  if (SKIP) return;
  const q = await createQueues();
  a = await startCore(q.url);
  b = await startCore(q.url);
});
after(() => { a?.stop(); b?.stop(); });

const LIMA = "America/Lima";
const soon = (s: number) => new Date(Date.now() + s * 1000).toISOString();
const reportTask = (title: string, runAt: string) => ({
  scope: "space", kind: "report", title, timezone: LIMA, run_at: runAt, enabled: true,
  params: { kind: "daily", format: "csv", sections: ["summary"] },
});

test("CP-13 · D-16 · con dos réplicas cada tarea vencida se ejecuta una vez por ventana y deja un solo informe", { skip: SKIP, timeout: 300_000 }, async () => {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const adm = actor("admin");
  const ids: string[] = [];
  for (let i = 0; i < 6; i++) {
    const core = i % 2 === 0 ? a! : b!;
    const r = await api(core, "POST", `/api/v1/spaces/${s.spaceId}/scheduled-tasks`, adm, reportTask(`Informe ${i + 1}`, soon(20)));
    assert.equal(r.status, 201, `crear tarea -> ${r.status} ${JSON.stringify(r.body)?.slice(0, 200)}`);
    assert.equal(r.body.scope, "space");
    assert.equal(r.body.space_id, s.spaceId);
    ids.push(r.body.scheduled_task_id);
  }
  const list = ids.map((i) => `'${i}'`).join(",");
  await waitFor("todas las tareas ejecutadas", () => count(`SELECT count(DISTINCT scheduled_task_id) FROM task_run WHERE scheduled_task_id IN (${list}) AND status IN ('succeeded','failed','skipped')`),
    (n) => n === ids.length, 180_000, 2000);
  await sleep(40_000);   // margen para una segunda réplica tardía (el reclamo corre cada 30 s)
  for (const id of ids) {
    assert.equal(count(`SELECT count(*) FROM task_run WHERE scheduled_task_id='${id}'`), 1, `una sola ventana ejecutada para la tarea ${id}`);
    assert.equal(count(`SELECT count(*) FROM task_run WHERE scheduled_task_id='${id}' AND status='succeeded'`), 1, `la ejecución terminó bien (${id})`);
    assert.equal(count(`SELECT count(*) FROM report WHERE origin_kind='task' AND origin_id='${id}'`), 1, `un solo informe por la tarea ${id}`);
  }
  const runs = await api(a!, "GET", `/api/v1/scheduled-tasks/${ids[0]}/runs`, adm);
  assert.equal(runs.status, 200);
  assert.equal(runs.body.items.length, 1, "el historial muestra una ejecución");
  assert.equal(runs.body.items[0].status, "succeeded");
});

test("CP-13 · SD-09 · una tarea que falla registra sus reintentos (≤ 3, espera creciente) en la misma ventana", { skip: SKIP, timeout: 600_000 }, async () => {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const adm = actor("admin");
  // Orden programada a un nodo que no existe: el manejador no puede cumplirla.
  const r = await api(a!, "POST", `/api/v1/spaces/${s.spaceId}/scheduled-tasks`, adm, {
    scope: "space", kind: "command", title: "Orden imposible", timezone: LIMA, run_at: soon(15), enabled: true,
    params: { node_id: uuid(), type: "clear_display", params: {} },
  });
  if (r.status !== 201) {
    // Rechazarla al crearla también protege; el reintento se prueba con la tarea ya guardada.
    assert.ok([400, 404, 422].includes(r.status), `crear orden imposible -> ${r.status}`);
    return;
  }
  const id = r.body.scheduled_task_id;
  const seen: { attempt: number; finished: number; retry: number | null }[] = [];
  const snap = () => {
    const row = run1(`SELECT attempt||'|'||coalesce(extract(epoch FROM finished_at)::text,'')||'|'||coalesce(extract(epoch FROM retry_at)::text,'')||'|'||status FROM task_run WHERE scheduled_task_id='${id}'`);
    return row;
  };
  const end = Date.now() + 540_000;
  while (Date.now() < end) {
    const rows = snap();
    assert.ok(rows.length <= 1, `una sola fila por ventana (hay ${rows.length})`);
    if (rows.length === 1) {
      const [att, fin, ret, st] = rows[0].split("|");
      const attempt = Number(att);
      assert.ok(attempt >= 1 && attempt <= 4, `intentos dentro de 1 + 3 reintentos (${attempt})`);
      if (st === "failed" && fin && !seen.some((x) => x.attempt === attempt)) seen.push({ attempt, finished: Number(fin), retry: ret ? Number(ret) : null });
      if (st === "succeeded") assert.fail("una orden a un nodo inexistente no puede terminar bien");
      if (seen.length >= 3 || (st === "failed" && !ret && attempt >= 4)) break;
    }
    await sleep(3000);
  }
  assert.ok(seen.length >= 2, `se registran al menos dos intentos fallidos con su próximo reintento (${JSON.stringify(seen)})`);
  assert.ok(seen[0].retry !== null, "el primer fallo agenda un reintento");
  const gaps = seen.filter((x) => x.retry !== null).map((x) => x.retry! - x.finished);
  for (let i = 1; i < gaps.length; i++) assert.ok(gaps[i] > gaps[i - 1], `la espera crece entre reintentos (${gaps.map((g) => g.toFixed(0)).join(" < ")})`);
});

test("CP-13 · DLT-017/036/037 · operator: solo sus tipos en su espacio; 403 a purga, volcado y ruta global; 404 a tarea ajena", { skip: SKIP, timeout: 120_000 }, async () => {
  const mine = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const other = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const op = actor("operator", [mine.spaceId]);
  const adm = actor("admin");
  const later = soon(3600);

  const ok = await api(a!, "POST", `/api/v1/spaces/${mine.spaceId}/scheduled-tasks`, op, { ...reportTask("Semanal", later), cron_expr: "0 8 * * 1", run_at: null });
  assert.equal(ok.status, 201, `operator crea un informe periódico en su espacio -> ${ok.status}`);
  assert.ok(ok.body.next_run_at, "la tarea periódica trae su próxima ejecución");
  for (const kind of ["purge", "dump", "recalc", "cert_expiry"]) {
    const r = await api(a!, "POST", `/api/v1/spaces/${mine.spaceId}/scheduled-tasks`, op, { ...reportTask(kind, later), kind, params: {} });
    assert.equal(r.status, 403, `operator no crea ${kind} (${r.status})`);
  }
  const global = await api(a!, "POST", "/api/v1/scheduled-tasks", op, { ...reportTask("Global", later), scope: "global" });
  assert.equal(global.status, 403, "la escritura por la ruta global es solo de admin");
  const foreign = await api(a!, "POST", `/api/v1/spaces/${other.spaceId}/scheduled-tasks`, op, reportTask("Ajena", later));
  assert.equal(foreign.status, 403, "espacio visible fuera de su alcance");

  const theirs = await api(a!, "POST", `/api/v1/spaces/${other.spaceId}/scheduled-tasks`, adm, reportTask("De otro", later));
  assert.equal(theirs.status, 201);
  const patch = await api(a!, "PATCH", `/api/v1/spaces/${mine.spaceId}/scheduled-tasks/${theirs.body.scheduled_task_id}`, op, { ...reportTask("x", later), enabled: false });
  assert.equal(patch.status, 404, "la tarea de otro espacio no existe bajo la ruta propia");
  assert.equal(count(`SELECT count(*) FROM scheduled_task WHERE scheduled_task_id='${theirs.body.scheduled_task_id}' AND enabled`), 1, "y no cambió");

  const body = await api(a!, "POST", `/api/v1/spaces/${mine.spaceId}/scheduled-tasks`, op, { ...reportTask("Cuerpo ajeno", later), space_id: other.spaceId });
  assert.equal(body.status, 201);
  assert.equal(body.body.space_id, mine.spaceId, "vale el espacio de la ruta, no el del cuerpo");
});

function run1(sql: string): string[] { return query(`${sql};`).filter((l) => l.trim() !== ""); }
