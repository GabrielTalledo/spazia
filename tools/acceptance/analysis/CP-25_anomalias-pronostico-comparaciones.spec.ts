// CP-25 · Anomalías con regla y referencia, pronóstico rotulado u oculto, IUV sin fuente oficial y comparación de modelos
// (SPEC-028 R1 a R8). Escenario protegido (`qa`). Presupuesto: ≤ 4 min.
// Entorno: ver ../assistant-actions/SPEC-028_f5-assistant-support.spec.ts.
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { randomBytes } from "node:crypto";
import { seedSite, actor, api, scalar, uuid, waitFor, ALWAYS_OPEN, type Core, type Site } from "../backend/SPEC-006_ingest-support.spec.ts";
import { limaDate, limaMidnight } from "../backend/SPEC-002_f3-support.spec.ts";
import { enabled, skipOf, startModel, boot, ask, sql, num, brief, type Model } from "../assistant-actions/SPEC-028_f5-assistant-support.spec.ts";

let core: Core | undefined, model: Model | undefined;
before(async () => { if (enabled("CP-25")) { model = await startModel(); core = await boot(model); } });
after(() => { core?.stop(); model?.close(); });
const opts = { skip: skipOf("CP-25"), timeout: 240_000 };

const VARS = ["temperature", "relative_humidity", "uv_index"];
const site = () => seedSite({ status: "active", openingHours: ALWAYS_OPEN, variables: VARS });
/** Instante de Lima: `daysAgo` días antes de hoy a las hh:mm. */
const at = (daysAgo: number, hh: number, mm = 0) => new Date(limaMidnight(daysAgo) + (hh * 60 + mm) * 60_000).toISOString();
const day = (daysAgo: number) => limaDate(limaMidnight(daysAgo) + 12 * 3_600_000);
/** Minutos consecutivos desde `from`; `value` es una expresión SQL en función de i (0..count-1). */
function minutes(s: Site, variable: string, from: string, count: number, value: string): void {
  sql(`
INSERT INTO reading_minute (space_id,variable_id,ts,mean,min,max,n,node_id,msg_id)
 SELECT '${s.spaceId}', v.variable_id, '${from}'::timestamptz + i * interval '1 minute', x.val, x.val, x.val, 1, '${s.nodeId}', gen_random_uuid()
   FROM variable_catalog v, generate_series(0,${count - 1}) i, LATERAL (SELECT (${value})::real AS val) x
  WHERE v.code='${variable}';`);
}
function hours(s: Site, variable: string, daysAgo: number, hour: number, mean: number, max = mean): void {
  sql(`
INSERT INTO reading_hour (space_id,variable_id,hour,sum,min,max,mean,n)
 SELECT '${s.spaceId}', variable_id, '${at(daysAgo, hour)}', ${mean * 60}, ${mean}, ${max}, ${mean}, 60 FROM variable_catalog WHERE code='${variable}';`);
}

test("CP-25 · tres anomalías sembradas, una por regla, con referencia; sin falsas ni duplicados; el asistente ve las mismas", opts, async () => {
  const s = site(), op = actor("operator", [s.spaceId]);
  // 56 días previos habituales de IUV a las 12 h: mediana 2,0 y MAD 0,4.
  for (let d = 2; d <= 57; d++) minutes(s, "uv_index", at(d, 12), 60, "1.6 + (i % 3) * 0.4");
  minutes(s, "uv_index", at(1, 12), 60, "9");
  minutes(s, "relative_humidity", at(1, 9), 10, "CASE WHEN i = 5 THEN 140 ELSE 50 END");
  minutes(s, "temperature", at(1, 10), 10, "CASE WHEN i < 5 THEN 20 ELSE 28 END");

  assert.ok(num("SELECT count(*) FROM scheduled_task WHERE kind='anomaly_scan'") >= 1, "existe la tarea diaria anomaly_scan");
  const force = () => sql("UPDATE scheduled_task SET next_run_at = clock_timestamp() - interval '1 second' WHERE kind='anomaly_scan';");
  const stored = () => num(`SELECT count(*) FROM anomaly WHERE space_id='${s.spaceId}'`);
  force();
  await waitFor("las anomalías persistidas", stored, (n) => n >= 3, 90_000);

  // `variable` es obligatorio en listSpaceAnomalies (q_variable): una consulta por variable del espacio.
  const urlOf = (v: string) => `/api/v1/spaces/${s.spaceId}/anomalies?variable=${v}&from=${day(1)}&to=${day(1)}&limit=100`;
  const url = urlOf("uv_index");
  const found: any[] = [];
  let total = 0;
  for (const v of VARS) {
    const r = await api(core!, "GET", urlOf(v), op);
    assert.equal(r.status, 200, brief(r));
    found.push(...r.body.items);
    total += r.body.total;
  }
  const got = found.map((a: any) => [a.variable, a.rule, a.observed, a.reference]).sort();
  assert.deepEqual(got, [
    ["relative_humidity", "impossible_value", 140, 100],
    ["temperature", "abrupt_jump", 28, 20],
    ["uv_index", "hour_of_week_deviation", 9, 2],
  ]);
  assert.equal(total, 3);
  for (const a of found) assert.ok(a.rule_label && a.explanation && typeof a.threshold === "number" && a.minutes >= 1, JSON.stringify(a));

  force();
  await new Promise((res) => setTimeout(res, 8_000));
  assert.equal(stored(), 3, "repetir la tarea no duplica");

  assert.equal((await api(core!, "GET", url, actor("user"))).status, 403);
  assert.equal((await api(core!, "GET", url, actor("operator", [site().spaceId]))).status, 403);

  model!.plan({ tool: "find_anomalies", input: { space_id: s.spaceId, variable: "uv_index", from: day(1), to: day(1) } });
  await ask(core!, op, s.spaceId, "¿Hubo anomalías de radiación ayer?");
  const out = model!.toolResults().at(-1);
  assert.ok(out && !out.isError, JSON.stringify(out));
  const items = JSON.parse(out.text).data.anomalies; // ToolOutFindAnomalies.anomalies
  assert.equal(items.length, 1, out.text.slice(0, 300));
  assert.equal(items[0].reference, 2);
});

test("CP-25 · pronóstico: con 27 días no disponible y sin valores; con 28 disponible, 24 horas y rótulo", opts, async () => {
  const run = async (days: number) => {
    const s = site(), op = actor("operator", [s.spaceId]);
    for (let d = 1; d <= days; d++) { hours(s, "uv_index", d, 12, 6); minutes(s, "uv_index", at(d, 12), 1, "6"); }
    const r = await api(core!, "GET", `/api/v1/spaces/${s.spaceId}/forecast`, op);
    assert.equal(r.status, 200, brief(r));
    assert.equal(r.body.label, "Referencial, no confiable");
    assert.equal(r.body.date, day(-1), "por omisión, mañana en la zona del espacio");
    return r.body;
  };
  const short = await run(27);
  assert.deepEqual([short.available, short.points, short.reason, short.days_with_data], [false, [], "insufficient_history", 27]);
  const full = await run(28);
  assert.deepEqual([full.available, full.points.length, full.days_with_data, full.weekday_samples], [true, 24, 28, 4]);
  assert.equal(full.points.find((p: any) => p.hour === 12).uv_index, 6);
  assert.equal(full.points.find((p: any) => p.hour === 3).uv_index, null, "sin dato no es cero (INV-03)");
});

test("CP-25 · sin fuente oficial: 200 con la serie medida, sin serie oficial ni error", opts, async () => {
  const s = site(), op = actor("operator", [s.spaceId]);
  hours(s, "uv_index", 1, 12, 5, 7);
  const r = await api(core!, "GET", `/api/v1/spaces/${s.spaceId}/uvi-comparison?date=${day(1)}`, op);
  assert.equal(r.status, 200, brief(r));
  assert.equal(r.body.official_available, false);
  const noon = r.body.hours.find((h: any) => h.hour === 12);
  assert.deepEqual([noon?.measured, noon?.forecast ?? null, noon?.difference ?? null], [7, null, null]);
  assert.deepEqual(Object.keys(r.body).filter((k) => /error|exception|trace|detail/i.test(k)), []);
});

test("CP-25 · comparación de modelos: exactitud con intervalo de Wilson sobre las campañas elegidas; solo administración", opts, async () => {
  const s = site(), admin = actor("admin", [], { mfa: true }), zone = uuid();
  const campaign = (hits: number, n: number) => {
    const model_ = uuid(), id = uuid(), name = `acc-${randomBytes(4).toString("hex")}`;
    sql(`
INSERT INTO model_version (model_version_id,name,version,artifact_key,sha256,input_size,status,counter)
 VALUES ('${model_}','${name}','1.0.0','acc/${name}','${randomBytes(32).toString("hex")}',640,'candidate',${100_000 + randomBytes(3).readUIntBE(0, 3)});
INSERT INTO validation_campaign (campaign_id,space_id,node_id,name,state,model_version_id,zones_version,created_by)
 VALUES ('${id}','${s.spaceId}','${s.nodeId}','${name}','completed','${model_}',1,'${admin.userId}');
INSERT INTO validation_session (session_id,space_id,campaign_id,starts_at,duration_s,state,auto_counts,manual_counts,mae,coverage,manual_by,manual_at)
 SELECT gen_random_uuid(),'${s.spaceId}','${id}',now() - (i || ' hours')::interval,60,'captured',
        jsonb_build_object('${zone}', jsonb_build_object('mean', CASE WHEN i <= ${hits} THEN 3 ELSE 8 END, 'samples', 4, 'ok_ratio', 1)),
        jsonb_build_object('${zone}', 3), CASE WHEN i <= ${hits} THEN 0 ELSE 5 END, 1, '${admin.userId}', now()
   FROM generate_series(1,${n}) i;`);
    return { id, label: `${name}@1.0.0` };
  };
  const a = campaign(8, 10), b = campaign(45, 50);
  const url = `/api/v1/validation/model-comparison?campaign_id=${a.id}&campaign_id=${b.id}`;
  const r = await api(core!, "GET", url, admin);
  assert.equal(r.status, 200, brief(r));
  assert.deepEqual([r.body.comparable, r.body.tolerance, r.body.confidence], [true, 1, 0.95]);
  const row = (label: string) => r.body.rows.find((x: any) => x.model_version === label);
  const check = (label: string, expected: number[]) => {
    const x = row(label);
    assert.ok(x, brief(r));
    [x.n, x.hits, x.accuracy, x.ci_low, x.ci_high, x.mae].forEach((v, i) => assert.ok(Math.abs(v - expected[i]) <= 0.0006, `${label}: ${JSON.stringify(x)}`));
  };
  check(a.label, [10, 8, 0.8, 0.49, 0.943, 1]);
  check(b.label, [50, 45, 0.9, 0.786, 0.957, 0.5]);
  assert.equal((await api(core!, "GET", url, actor("operator", [s.spaceId]))).status, 403);
  const empty = uuid();
  sql(`INSERT INTO validation_campaign (campaign_id,space_id,node_id,name,state,model_version_id,zones_version,created_by)
 SELECT '${empty}',space_id,node_id,'acc-sin-muestras','completed',model_version_id,1,created_by FROM validation_campaign WHERE campaign_id='${a.id}';`);
  assert.equal((await api(core!, "GET", `/api/v1/validation/model-comparison?campaign_id=${empty}`, admin)).status, 422);
  assert.equal(scalar(`SELECT count(*) FROM validation_session WHERE campaign_id='${empty}'`), "0");
});
