// CP-14 · Reportes programados y su correo (RF-16; 03 F-05, D-16; FE-49; ADR-0015).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención: un informe pedido bajo demanda o por una tarea programada termina «ready» en el formato pedido (PDF o Excel real) y
// solo se descarga con sesión y alcance: la ruta autenticada firma un enlace de vida corta. Si el núcleo cae a mitad de una
// ejecución programada, al volver no hay una segunda ejecución ni un segundo informe para esa ventana.
// No cubre aquí (lo cubren las pruebas de integración del lote con el doble de correo): que el envío se marque antes de enviar.
// Presupuesto: ≤ 10 min.
// Ejecución: node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/backend/CP-14_reportes-programados.spec.ts
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import {
  createQueues, startCore, seedSite, waitFor, sleep, count, actor, api, ALWAYS_OPEN, type Core, type Queues, type Site, type Actor,
} from "./SPEC-006_ingest-support.spec.ts";
import { f3Skip, limaDate, limaMidnight } from "./SPEC-002_f3-support.spec.ts";

const SKIP = await f3Skip();
let q: Queues, core: Core | undefined;
before(async () => { if (SKIP) return; q = await createQueues(); core = await startCore(q.url); });
after(() => core?.stop());

const reportOf = async (s: Site, who: Actor, id: string) =>
  ((await api(core!, "GET", `/api/v1/spaces/${s.spaceId}/reports?limit=100`, who)).body?.items ?? []).find((r: any) => r.report_id === id);

async function fetchFile(url: string, cookie?: string): Promise<{ status: number; type: string; bytes: Buffer }> {
  const abs = /^https?:/.test(url) ? url : `http://127.0.0.1:${core!.port}${url}`;
  const res = await fetch(abs, { headers: cookie ? { cookie } : {} });
  return { status: res.status, type: res.headers.get("content-type") ?? "", bytes: Buffer.from(await res.arrayBuffer()) };
}

test("CP-14 · F-05 · informe bajo demanda en PDF y en Excel: termina ready y la descarga exige sesión y alcance", { skip: SKIP, timeout: 300_000 }, async () => {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const op = actor("operator", [s.spaceId]);
  const stranger = actor("operator", []);
  const period = { period_start: limaDate(limaMidnight(7)), period_end: limaDate(limaMidnight(1)) };
  for (const [format, magic] of [["pdf", "%PDF"], ["xlsx", "PK"]] as const) {
    const r = await api(core!, "POST", `/api/v1/spaces/${s.spaceId}/reports`, op, { kind: "custom", format, sections: ["summary", "environment"], ...period });
    assert.equal(r.status, 202, `pedir informe ${format} -> ${r.status} ${JSON.stringify(r.body)?.slice(0, 200)}`);
    assert.ok(["queued", "running", "ready"].includes(r.body.status));
    const id = r.body.report_id;
    const done = await waitFor(`informe ${format} listo`, () => reportOf(s, op, id), (x) => x?.status === "ready" || x?.status === "failed", 180_000, 2000);
    assert.equal(done.status, "ready", `el informe ${format} no debe fallar`);
    assert.deepEqual([...done.sections].sort(), ["environment", "summary"], "conserva las secciones pedidas");

    const anon = await api(core!, "GET", `/api/v1/spaces/${s.spaceId}/reports/${id}/download`, null);
    assert.equal(anon.status, 401, "sin sesión no hay enlace");
    const out = await api(core!, "GET", `/api/v1/spaces/${s.spaceId}/reports/${id}/download`, stranger);
    assert.equal(out.status, 403, "un operador sin el espacio no obtiene el enlace");
    const d = await api(core!, "GET", `/api/v1/spaces/${s.spaceId}/reports/${id}/download`, op);
    assert.equal(d.status, 200);
    const ttl = Date.parse(d.body.expires_at) - Date.now();
    assert.ok(ttl > 0 && ttl <= 60 * 60_000, `enlace de vida corta (${Math.round(ttl / 1000)} s)`);
    const f = await fetchFile(d.body.url, op.cookie);
    assert.equal(f.status, 200, `el enlace firmado descarga (${f.status})`);
    assert.equal(f.bytes.subarray(0, magic.length).toString("latin1"), magic, `archivo ${format} real`);
  }
});

test("CP-14 · D-16 · tras una caída a mitad de la ejecución programada no hay segunda ejecución ni segundo informe", { skip: SKIP, timeout: 480_000 }, async () => {
  const s = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const adm = actor("admin");
  const op = actor("operator", [s.spaceId]);
  const r = await api(core!, "POST", `/api/v1/spaces/${s.spaceId}/scheduled-tasks`, op, {
    scope: "space", kind: "report", title: "Informe diario", timezone: "America/Lima", enabled: true,
    run_at: new Date(Date.now() + 20_000).toISOString(), params: { kind: "daily", format: "pdf", sections: ["summary"] },
  });
  assert.equal(r.status, 201, `programar informe -> ${r.status} ${JSON.stringify(r.body)?.slice(0, 200)}`);
  const id = r.body.scheduled_task_id;
  await waitFor("ejecución reclamada", () => count(`SELECT count(*) FROM task_run WHERE scheduled_task_id='${id}'`), (n) => n >= 1, 120_000, 250);
  core!.stop();                                   // caída en plena ejecución (o recién terminada)
  await sleep(5000);
  core = await startCore(q.url);
  await waitFor("ventana cerrada tras el reinicio", () => count(`SELECT count(*) FROM task_run WHERE scheduled_task_id='${id}' AND status IN ('succeeded','failed','skipped')`),
    (n) => n >= 1, 240_000, 2000);
  await sleep(35_000);
  assert.equal(count(`SELECT count(*) FROM task_run WHERE scheduled_task_id='${id}'`), 1, "una sola ejecución para la ventana");
  assert.ok(count(`SELECT count(*) FROM report WHERE origin_kind='task' AND origin_id='${id}'`) <= 1, "a lo sumo un informe por la ventana");
  assert.equal(count(`SELECT count(*) FROM report WHERE origin_kind='task' AND origin_id='${id}' AND status='ready'`), 1, "y queda listo");
  const runs = await api(core, "GET", `/api/v1/scheduled-tasks/${id}/runs`, adm);
  assert.equal(runs.status, 200);
  assert.equal(runs.body.items.length, 1);
});
