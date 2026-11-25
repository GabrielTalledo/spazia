// RF-08 · Series acotadas a 500 puntos con extremos y huecos «sin dato» (SPEC-006 R20, R16; INV-03; 03 §11 OC-02).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención: GET /series de cualquier rango (1 hora, 1 día, 1 mes, 1 año y 2 años) devuelve como máximo 500 puntos en una
// sola respuesta, con la granularidad que el rango exige (minuto ≤ 500 minutos, hora ≤ 500 horas, si no día; más de 500 días
// se reduce sobre el agregado diario conservando extremos). Cada punto lleva n; los huecos son nulos con n = 0, nunca 0.
// La serie refleja una lectura ingerida después de una consulta previa (la caché se invalida con la ingesta).
// Los datos de hora y día se preparan directamente en la base (equivalen a lo que deja la ingesta de LOTE-F1-04).
// Ejecución: node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/backend/RF-08_serie-acotada.spec.ts
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import {
  createQueues, startCore, seedSite, send, waitFor, readingsMsg, stat, minuteFloor, run, uuid, actor, api, iso,
  type Queues, type Core, type Site,
} from "./SPEC-006_ingest-support.spec.ts";

let q: Queues, core: Core;
before(async () => { q = await createQueues(); core = await startCore(q.url); });
after(() => core?.stop());

const SPIKE = 41.5, DIP = 3.5;
const VAR = "(SELECT variable_id FROM variable_catalog WHERE code='temperature')";
const exec = (sql: string) => { const r = run(sql); assert.equal(r.status, 0, `preparación fallida:\n${r.err.split("\n").slice(0, 6).join("\n")}`); };

async function series(s: Site, fromMs: number, toMs: number, headers: Record<string, string> = {}) {
  const who = actor("operator", [s.spaceId]);
  const r = await api(core, "GET", `/api/v1/spaces/${s.spaceId}/series?variable=temperature&from=${iso(fromMs)}&to=${iso(toMs)}`, who, undefined, headers);
  assert.equal(r.status, 200, `GET /series -> ${r.status} ${JSON.stringify(r.body)?.slice(0, 200)}`);
  return r.body;
}
function checkCommon(body: any, label: string) {
  const pts: any[] = body.points;
  assert.ok(Array.isArray(pts) && pts.length > 0, `${label}: hay puntos`);
  assert.ok(pts.length <= 500, `${label}: ${pts.length} puntos > 500`);
  assert.equal(body.next_cursor, null, `${label}: la serie entera cabe en una respuesta`);
  for (const p of pts) {
    assert.equal(typeof p.n, "number", `${label}: cada punto lleva n`);
    if (p.n === 0) assert.ok(p.mean === null && p.min === null && p.max === null, `${label}: punto con n = 0 y medidas no nulas en ${p.ts}`);
    else assert.equal(typeof p.mean, "number", `${label}: punto con n > 0 sin media en ${p.ts}`);
    assert.ok(p.mean !== 0 && p.min !== 0 && p.max !== 0, `${label}: un 0 fabricado en ${p.ts} (los datos nunca valen 0)`);
  }
  const maxes = pts.map((p) => p.max).filter((v) => v !== null);
  const mins = pts.map((p) => p.min).filter((v) => v !== null);
  assert.ok(Math.abs(Math.max(...maxes) - SPIKE) < 0.05, `${label}: el máximo ${SPIKE} se conserva (visto ${Math.max(...maxes)})`);
  assert.ok(Math.abs(Math.min(...mins) - DIP) < 0.05, `${label}: el mínimo ${DIP} se conserva (visto ${Math.min(...mins)})`);
  return pts;
}

/** Fecha civil de hoy en America/Lima (UTC−5 fijo) y el instante UTC de su medianoche. */
const LIMA = 5 * 3600000;
const todayLima = () => new Date(Date.now() - LIMA).toISOString().slice(0, 10);
const limaMidnightMs = (date: string) => Date.parse(`${date}T00:00:00Z`) + LIMA;

function seedDays(s: Site, days: number, gap: number, spike: number, dip: number) {
  const today = todayLima();
  exec(`
INSERT INTO reading_day (space_id,variable_id,day,sum,min,max,mean,n,computed_at)
SELECT '${s.spaceId}', ${VAR}, DATE '${today}' - i, (20 + i % 5) * 1440,
       CASE WHEN i = ${dip} THEN ${DIP} ELSE 19.5 + i % 5 END,
       CASE WHEN i = ${spike} THEN ${SPIKE} ELSE 20.5 + i % 5 END,
       20 + i % 5, 1440, now()
  FROM generate_series(1, ${days}) AS i WHERE i <> ${gap};`);
  return { fromMs: limaMidnightMs(today) - days * 86400000, toMs: limaMidnightMs(today) };
}

test("RF-08 · R20/R16 · 1 hora: 60 puntos por minuto, extremos, hueco nulo con n = 0, y la lectura ingerida después aparece", async () => {
  const s = seedSite({ status: "active" });
  const to = minuteFloor(Date.now()) - 60000, from = to - 3600000;
  const at = (i: number) => `to_timestamp(${(from + i * 60000) / 1000})`;
  exec(`
INSERT INTO reading_minute (space_id,variable_id,ts,mean,min,max,n,node_id,msg_id,ts_skewed,ingested_at)
SELECT '${s.spaceId}', ${VAR}, to_timestamp(${from / 1000} + i * 60),
       CASE WHEN i = 33 THEN NULL ELSE 20 + i % 5 END,
       CASE WHEN i = 33 THEN NULL WHEN i = 8 THEN ${DIP} ELSE 19.5 + i % 5 END,
       CASE WHEN i = 33 THEN NULL WHEN i = 40 THEN ${SPIKE} ELSE 20.5 + i % 5 END,
       CASE WHEN i = 33 THEN 0 ELSE 6 END, '${s.nodeId}', '${uuid()}', false, now()
  FROM generate_series(0, 59) AS i WHERE i <> 17;`);
  const b1 = await series(s, from, to);
  assert.equal(b1.granularity, "minute", "60 minutos caben en granularidad de minuto");
  const pts = checkCommon(b1, "1 hora");
  assert.equal(pts.length, 60, "un punto por minuto del rango [from, to)");
  const gapTs = from + 17 * 60000;
  const gap = pts.find((p) => Date.parse(p.ts) === gapTs);
  assert.ok(gap && gap.n === 0 && gap.mean === null, "el minuto sin fila aparece como hueco nulo con n = 0");
  assert.equal(pts.filter((p) => p.n > 0).length, 58, "58 minutos con datos (uno sin fila y uno con n = 0)");

  // Una lectura que llega después para el minuto del hueco debe verse en la siguiente consulta.
  await send(q.url, [readingsMsg({ nodeId: s.nodeId, receivedAtMs: Date.now() }, { minutes: [[gapTs, stat(22, 6)]] })]);
  await waitFor("minuto del hueco guardado", () => Number(run(`SELECT count(*) FROM reading_minute WHERE space_id='${s.spaceId}' AND ts=${at(17)}`).out.trim()), (n) => n === 1, 60_000, 500);
  const b2 = await series(s, from, to);
  const filled = b2.points.find((p: any) => Date.parse(p.ts) === gapTs);
  assert.ok(filled && filled.n > 0 && Math.abs(filled.mean - 22) < 0.05, "la serie ya no sirve la versión anterior tras la ingesta");
});

test("RF-08 · R20 · 1 día: granularidad de hora, ≤ 500 puntos, extremos y hueco nulo", async () => {
  const s = seedSite({ status: "active" });
  const to = Math.floor(Date.now() / 3600000) * 3600000 - 3600000, from = to - 24 * 3600000;
  exec(`
INSERT INTO reading_hour (space_id,variable_id,hour,sum,min,max,mean,n,computed_at)
SELECT '${s.spaceId}', ${VAR}, to_timestamp(${from / 1000} + i * 3600), (20 + i % 5) * 360,
       CASE WHEN i = 20 THEN ${DIP} ELSE 19.5 + i % 5 END,
       CASE WHEN i = 12 THEN ${SPIKE} ELSE 20.5 + i % 5 END, 20 + i % 5, 360, now()
  FROM generate_series(0, 23) AS i WHERE i <> 5;`);
  const b = await series(s, from, to);
  assert.equal(b.granularity, "hour", "1440 minutos superan 500: se usa la hora");
  const pts = checkCommon(b, "1 día");
  assert.equal(pts.filter((p) => p.n > 0).length, 23);
  const gap = pts.find((p) => Date.parse(p.ts) === from + 5 * 3600000);
  assert.ok(gap && gap.n === 0 && gap.mean === null, "la hora sin datos es un hueco nulo con n = 0");
});

for (const [label, days, gap, spike, dip] of [["1 mes", 30, 9, 14, 22], ["1 año", 365, 100, 200, 300]] as const) {
  test(`RF-08 · R20 · ${label}: granularidad de día, ≤ 500 puntos, extremos y un hueco nulo`, async () => {
    const s = seedSite({ status: "active" });
    const { fromMs, toMs } = seedDays(s, days, gap, spike, dip);
    const b = await series(s, fromMs, toMs);
    assert.equal(b.granularity, "day", `${days * 24} horas superan 500: se usa el día`);
    const pts = checkCommon(b, label);
    assert.equal(pts.filter((p) => p.n > 0).length, days - 1, "un punto con datos por día civil, salvo el hueco");
    assert.ok(pts.some((p) => p.n === 0 && p.mean === null), "el día sin datos aparece como hueco nulo con n = 0");
  });
}

test("RF-08 · R20/OC-02 · 2 años (730 días > 500): la reducción deja ≤ 500 puntos y conserva el máximo y el mínimo", async () => {
  const s = seedSite({ status: "active" });
  const { fromMs, toMs } = seedDays(s, 730, 0, 333, 611);
  const b = await series(s, fromMs, toMs);
  assert.equal(b.granularity, "day");
  checkCommon(b, "2 años");
});
