// FE-110 · FE-115 · Gráficos fieles a los datos y resumen de reporte (SPEC-020; 03 D-10; RNF-19).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención:
//  - FE-110: toda figura que acompaña una consulta guiada cumple chart-spec v1, cita el resultado del que sale,
//    no contiene marcas ni enlaces y no inventa cifras: cada valor graficado proviene del resultado citado.
//  - FE-115: el resumen de un reporte solo se genera, lee y publica con el interruptor activo y con modelo disponible;
//    sin ellos responde 409 sin afectar la descarga del reporte; es de operador/administrador.
// Limitación declarada: el comportamiento con modelo (prefiltro, verificador, resumen bloqueado) no se cubre aquí por no
// existir un formato de proveedor fijado; lo cubre la evaluación PV-08 del lote 08.
// Compuerta: ACCEPT_F4=FE-110,FE-115 (o all). Presupuesto: ≤ 8 min.
// Ejecución: ACCEPT_F4=all node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/backend/FE-110_F4-03_graficos-y-resumen-de-reporte.spec.ts
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { createQueues, startCore, seedSite, send, waitFor, actor, api, ALWAYS_OPEN, type Core, type Queues, type Site } from "./SPEC-006_ingest-support.spec.ts";
import { f3Skip, multiReadings, limaDate } from "./SPEC-002_f3-support.spec.ts";
import { skipOf, gq, schemaErrors, numbersOf, hasMarkup, withSwitch } from "./SPEC-019_f4-support.spec.ts";

const ENV = await f3Skip();
let q: Queues, core: Core | undefined, site: Site;
const MIN = 60_000;
const start = Math.floor((Date.now() - 4 * 3600_000) / MIN) * MIN;
before(async () => {
  if (ENV) return;
  q = await createQueues();
  core = await startCore(q.url, { SPAZIA_ASSISTANT_PROVIDER: "none" });
  site = seedSite({ status: "active", openingHours: ALWAYS_OPEN });
  const mins: [number, Record<string, number>][] = [];
  for (let i = 0; i < 240; i++) mins.push([start + i * MIN, { temperature: 20 + (i % 60) / 10 }]);
  for (let i = 0; i < mins.length; i += 60) await send(q.url, [multiReadings(site, mins.slice(i, i + 60))]);
  await waitFor("lecturas ingeridas", async () => (await api(core!, "GET", `/api/v1/spaces/${site.spaceId}/current`, actor("admin"))).status, (s) => s < 500, 60_000, 2000);
  await new Promise((r) => setTimeout(r, 15_000));
});
after(() => core?.stop());

const A = "/api/v1/assistant";
const CHART = "urn:spazia:schema:chart-spec:1";

test("FE-110 · cada consulta guiada graficable devuelve una figura válida que cita su resultado y no inventa cifras", { skip: skipOf("FE-110", ENV), timeout: 300_000 }, async () => {
  const op = actor("operator", [site.spaceId]);
  const cat = (await api(core!, "GET", `${A}/guided-queries`, op)).body.items as any[];
  const chartable = cat.filter((c) => c.chartable);
  assert.ok(chartable.length >= 2, "hay al menos dos consultas graficables");
  const day = limaDate(Date.now());
  let withChart = 0;
  for (const c of chartable) {
    const body = gq(site.spaceId, { date: day, variable: "temperature", from: new Date(start).toISOString(), to: new Date(start + 240 * MIN).toISOString() });
    const r = await api(core!, "POST", `${A}/guided-queries/${c.guided_query_key}`, op, body);
    if (r.status !== 200) continue; // una consulta puede exigir otros parámetros; se exige al menos un caso útil abajo
    const chart = r.body.chart;
    if (!chart) continue;
    withChart++;
    assert.equal(schemaErrors(CHART, chart), 0, `${c.guided_query_key}: la figura cumple chart-spec`);
    assert.ok(chart.result_ids.includes(r.body.result.result_id), `${c.guided_query_key}: la figura cita el resultado`);
    const own = new Set(numbersOf(r.body.result.data).map((n) => Number(n.toFixed(2))));
    const drawn = chart.series.flatMap((s: any) => s.points.flat()).filter((v: unknown) => typeof v === "number") as number[];
    const foreign = drawn.filter((n) => !own.has(Number(n.toFixed(2))));
    assert.equal(foreign.length, 0);
    assert.ok(!hasMarkup(JSON.stringify([chart.title, chart.x_label, chart.y_label, chart.series.map((s: any) => s.name)])), "sin marcas ni enlaces");
  }
  assert.ok(withChart >= 1, "al menos una consulta con datos produjo figura");
});

test("FE-110 · una figura con datos sembrados refleja los valores medidos (no sustituye ni redondea de más)", { skip: skipOf("FE-110", ENV), timeout: 300_000 }, async () => {
  const op = actor("operator", [site.spaceId]);
  const r = await api(core!, "POST", `${A}/guided-queries/hourly_profile`, op, gq(site.spaceId, { variable: "temperature", from: new Date(start).toISOString(), to: new Date(start + 240 * MIN).toISOString() }));
  assert.equal(r.status, 200);
  assert.ok(r.body.chart, "el perfil horario se grafica");
  const ys = r.body.chart.series.flatMap((s: any) => s.points.map((p: any[]) => p[1])).filter((v: any) => typeof v === "number");
  assert.ok(ys.length >= 3);
  assert.ok(ys.every((v: number) => v >= 19.9 && v <= 26.1), "los valores graficados están en el rango realmente ingerido (20 a 25.9)");
});

const mkReport = async (who: any) => {
  const day = limaDate(Date.now());
  const r = await api(core!, "POST", `/api/v1/spaces/${site.spaceId}/reports`, who, { kind: "custom", format: "pdf", sections: ["summary", "environment"], period_start: day, period_end: day });
  assert.equal(r.status, 202);
  const id = r.body.report_id;
  await waitFor("informe listo", async () => ((await api(core!, "GET", `/api/v1/spaces/${site.spaceId}/reports?limit=100`, who)).body?.items ?? []).find((x: any) => x.report_id === id),
    (x: any) => x?.status === "ready" || x?.status === "failed", 180_000, 2000);
  return id as string;
};

test("FE-115 · sin proveedor de modelo: generar el resumen responde 409, publicar no prospera y la descarga del reporte sigue en 200", { skip: skipOf("FE-115", ENV), timeout: 400_000 }, async () => {
  const op = actor("operator", [site.spaceId]);
  const id = await mkReport(op);
  const base = `/api/v1/spaces/${site.spaceId}/reports/${id}`;
  assert.equal((await api(core!, "GET", `${base}/summary`, op)).status, 404, "sin resumen generado no hay qué leer");
  assert.equal((await api(core!, "POST", `${base}/summary`, op)).status, 409);
  const pub = await api(core!, "POST", `${base}/summary/publish`, op);
  assert.ok(pub.status >= 400, `publicar sin resumen no es éxito (observado ${pub.status})`);
  assert.equal((await api(core!, "GET", `${base}/download`, op)).status, 200, "el reporte sigue descargable");
});

test("FE-115 · con el interruptor de resumen apagado responde 409 con su motivo; un usuario no puede pedir ni leer el resumen", { skip: skipOf("FE-115", ENV), timeout: 400_000 }, async () => {
  const op = actor("operator", [site.spaceId]), adm = actor("admin", [], { mfa: true }), u = actor("user");
  const id = await mkReport(op);
  const base = `/api/v1/spaces/${site.spaceId}/reports/${id}`;
  const restore = await withSwitch(core!, adm, "ai_report_summary", false);
  try {
    const r = await api(core!, "POST", `${base}/summary`, op);
    assert.equal(r.status, 409);
    assert.match(JSON.stringify(r.body), /ai_disabled|ai_unavailable/);
    assert.equal((await api(core!, "GET", `${base}/download`, op)).status, 200);
  } finally { await restore(); }
  assert.equal((await api(core!, "POST", `${base}/summary`, u)).status, 403);
  assert.equal((await api(core!, "GET", `${base}/summary`, u)).status, 403);
});
