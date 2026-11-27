// CP-09 · Indicadores IND frente a cálculo de referencia con datos sintéticos (RF-15; 02 §6; FE-46, FE-76; INV-03; DLT-022).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención: con historia sintética entrada por la ingesta normal (backfill), los indicadores y patrones coinciden con un cálculo
// de referencia hecho aquí: IUV máximo diario (IND-01), completitud (IND-22) y perfil horario (IND-04, mediana y P10–P90);
// un día sin datos da valor nulo y completitud 0, nunca 0 inventado; con menos días que el mínimo el patrón se declara
// insuficiente; cada indicador tiene su definición visible; user solo pide el perfil horario.
// Presupuesto: ≤ 8 min.
// Ejecución: node --experimental-strip-types --test --test-concurrency=1 tools/acceptance/backend/CP-09_indicadores-referencia.spec.ts
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import {
  createQueues, startCore, seedSite, send, waitFor, count, actor, api, ALWAYS_OPEN, type Core, type Queues, type Site,
} from "./SPEC-006_ingest-support.spec.ts";
import { f3Skip, limaMidnight, limaDate, limaHour, multiReadings, type MinuteValues } from "./SPEC-002_f3-support.spec.ts";

const SKIP = await f3Skip();
let q: Queues, core: Core | undefined;
before(async () => { if (SKIP) return; q = await createQueues(); core = await startCore(q.url); });
after(() => core?.stop());

const MIN = 60_000;
const near = (a: number | null, b: number, tol = 1e-3) => a !== null && Math.abs(a - b) <= tol * Math.max(1, Math.abs(b));

/** Tres días (hace 4, 3 y 2 días) con datos de 10:00 a 21:59 de Lima: 720 minutos por día. Hace 5 días: sin datos. */
const DAYS = [4, 3, 2];
const tempAt = (ts: number) => 10 + limaHour(ts);                 // constante dentro de cada hora: percentiles exactos
const uvAt = (ts: number, day: number) => (limaHour(ts) === 13 && new Date(ts).getUTCMinutes() === 37 ? 9.5 + day / 10 : 3);

async function seedHistory(s: Site): Promise<void> {
  const msgs = [];
  for (const d of DAYS) {
    const start = limaMidnight(d) + 10 * 60 * MIN;
    const minutes: [number, MinuteValues][] = [];
    for (let i = 0; i < 720; i++) { const ts = start + i * MIN; minutes.push([ts, { temperature: tempAt(ts), uv_index: uvAt(ts, d) }]); }
    msgs.push(multiReadings(s, minutes, { reason: "backfill" }));
  }
  await send(q.url, msgs);
  await waitFor("historia sintética guardada", () => count(`SELECT count(*) FROM reading_minute WHERE space_id='${s.spaceId}'`),
    (n) => n === 720 * DAYS.length * 2, 120_000, 1000);
}

let site: Site | undefined;
async function seeded(): Promise<Site> {
  if (!site) { site = seedSite({ status: "active", openingHours: ALWAYS_OPEN, variables: ["temperature", "uv_index"] }); await seedHistory(site); }
  return site;
}

test("CP-09 · IND-01 e IND-22 frente a la referencia; el día sin datos es nulo con completitud 0 (INV-03)", { skip: SKIP, timeout: 300_000 }, async () => {
  const s = await seeded();
  const op = actor("operator", [s.spaceId]);
  const from = new Date(limaMidnight(5)).toISOString(), to = new Date(limaMidnight(1)).toISOString();
  const get = async (code: string) =>
    (await api(core!, "GET", `/api/v1/spaces/${s.spaceId}/indicators?indicator_code=${code}&from=${encodeURIComponent(from)}&to=${encodeURIComponent(to)}`, op)).body;
  const byDay = (rows: any[]) => new Map<string, any>((Array.isArray(rows) ? rows : []).map((r) => [r.day, r]));

  const ind01 = byDay(await waitFor("IND-01 calculado para los días con historia", () => get("IND-01"),
    (rows) => Array.isArray(rows) && DAYS.every((d) => byDay(rows).get(limaDate(limaMidnight(d)))?.value != null), 180_000, 3000));
  for (const d of DAYS) {
    const row = ind01.get(limaDate(limaMidnight(d)));
    assert.ok(near(row.value, 9.5 + d / 10), `IND-01 del día −${d}: ${row.value} frente a ${9.5 + d / 10}`);
    assert.ok(near(row.completeness, 0.5, 0.01), `completitud del día −${d}: ${row.completeness} frente a 0,5 (720 de 1440)`);
  }
  const empty = ind01.get(limaDate(limaMidnight(5)));
  if (empty) {
    assert.equal(empty.value, null, "sin datos el valor es nulo, no 0");
    assert.equal(empty.completeness, 0, "y la completitud es 0");
  }

  const ind22 = byDay(await get("IND-22"));
  for (const d of DAYS) {
    const v = ind22.get(limaDate(limaMidnight(d)))?.value;
    assert.ok(near(v, 0.5, 0.01) || near(v, 50, 0.01), `IND-22 del día −${d}: ${v} frente a 0,5 (o 50 %)`);
  }
});

test("CP-09 · IND-04 perfil horario igual a la referencia; patrones con días insuficientes y alcance de user", { skip: SKIP, timeout: 300_000 }, async () => {
  const s = await seeded();
  const op = actor("operator", [s.spaceId]);
  const usr = actor("user");
  const from = encodeURIComponent(new Date(limaMidnight(5)).toISOString()), to = encodeURIComponent(new Date(limaMidnight(1)).toISOString());
  const p = await api(core!, "GET", `/api/v1/spaces/${s.spaceId}/patterns?variable=temperature&kind=hourly_profile&from=${from}&to=${to}`, op);
  assert.equal(p.status, 200, `perfil horario -> ${p.status} ${JSON.stringify(p.body)?.slice(0, 200)}`);
  assert.equal(p.body.days_with_data, DAYS.length, "días con datos");
  assert.equal(p.body.sufficient, DAYS.length >= p.body.min_days, "sufficient coherente con min_days");
  for (let h = 10; h <= 21; h++) {
    const c = p.body.cells.find((x: any) => x.hour === h);
    assert.ok(c, `celda de la hora ${h}`);
    for (const k of ["p10", "p50", "p90"]) assert.ok(near(c[k], 10 + h), `hora ${h} ${k}: ${c[k]} frente a ${10 + h}`);
  }
  for (const c of p.body.cells.filter((x: any) => x.hour < 10 || x.hour > 21)) {
    assert.equal(c.p50, null, `hora ${c.hour} sin datos: nula, no 0`);
  }

  const dh = await api(core!, "GET", `/api/v1/spaces/${s.spaceId}/patterns?variable=temperature&kind=day_hour&from=${from}&to=${to}`, op);
  assert.equal(dh.status, 200);
  assert.ok(dh.body.min_days > DAYS.length, `el mapa día × hora pide más días que los ${DAYS.length} sembrados (min_days ${dh.body.min_days})`);
  assert.equal(dh.body.sufficient, false, "con días insuficientes se declara");

  const pub = await api(core!, "GET", `/api/v1/spaces/${s.spaceId}/patterns?variable=temperature&kind=hourly_profile&from=${from}&to=${to}`, usr);
  assert.equal(pub.status, 200, "user pide el perfil horario");
  const deny = await api(core!, "GET", `/api/v1/spaces/${s.spaceId}/patterns?variable=temperature&kind=day_hour&from=${from}&to=${to}`, usr);
  assert.equal(deny.status, 403, "user no pide otros patrones");
});

test("CP-09 · cada indicador expone su definición (fuente, operación, granularidad, gráfico y decisión)", { skip: SKIP, timeout: 60_000 }, async () => {
  const op = actor("operator");
  const r = await api(core!, "GET", "/api/v1/indicator-definitions", op);
  assert.equal(r.status, 200);
  const codes = new Set(r.body.map((d: any) => d.indicator_code));
  for (let i = 1; i <= 26; i++) assert.ok(codes.has(`IND-${String(i).padStart(2, "0")}`), `definición de IND-${String(i).padStart(2, "0")}`);
  assert.ok(codes.has("IND-30"), "definición de IND-30");
  for (const d of r.body) for (const k of ["name", "source", "operation", "granularity", "chart", "decision"]) {
    assert.ok(typeof d[k] === "string" && d[k].trim().length > 0, `${d.indicator_code}.${k} no vacío`);
  }
  const ind18 = r.body.find((d: any) => d.indicator_code === "IND-18");
  assert.ok(ind18, "IND-18 figura aunque dependa de eventos");
});
