// SPEC-001 R10 · EXPLAIN de los patrones de acceso AP-01, 03, 04, 06, 07, 08 y 16 y lista cerrada de índices (data-model §4).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Juego sintético fijo: 1 espacio con 8 variables y 31 días de minutos (357 120 filas de reading_minute); ≥ 10^4 filas en
// space_state, reading_hour, node_assignment (5 % abiertas) y command (95 % en estado final); ANALYZE y planificador por defecto.
// Ejecución: node --experimental-strip-types --test tools/acceptance/backend/SPEC-001_schema-explain-ap.spec.ts
import { before, after, test } from "node:test";
import assert from "node:assert/strict";
import { readFileSync } from "node:fs";
import { join } from "node:path";
import { run, scalar, uuid, slug } from "./SPEC-001_schema-support.spec.ts";

const M = uuid();          // espacio principal del juego
const N0 = uuid();         // nodo emisor lógico de las lecturas
const VARS = `(SELECT variable_id FROM variable_catalog WHERE code IN ('temperature','relative_humidity','uv_index','occupancy') OR code LIKE 'zz_acc_%')`;
const TAG = "acc-ex";

const CLEANUP = `
DELETE FROM command WHERE node_id IN (SELECT node_id FROM node WHERE hardware_model = '${TAG}-model');
DELETE FROM node_assignment WHERE space_id IN (SELECT space_id FROM space WHERE name LIKE '${TAG}%');
DELETE FROM reading_minute WHERE space_id IN (SELECT space_id FROM space WHERE name LIKE '${TAG}%');
DELETE FROM reading_hour WHERE space_id IN (SELECT space_id FROM space WHERE name LIKE '${TAG}%');
DELETE FROM space_state WHERE space_id IN (SELECT space_id FROM space WHERE name LIKE '${TAG}%');
DELETE FROM space_variable WHERE space_id IN (SELECT space_id FROM space WHERE name LIKE '${TAG}%');
DELETE FROM node WHERE hardware_model = '${TAG}-model';
DELETE FROM space WHERE name LIKE '${TAG}%';
DELETE FROM variable_catalog WHERE code LIKE 'zz_acc_%';`;

before(() => {
  run(CLEANUP);
  const seed = run(`
INSERT INTO variable_catalog (variable_id,code,unit,valid_min,valid_max,precision,categories,source)
  SELECT 30000 + g, 'zz_acc_' || g, 'u', 0, 100, 1, '[]', 'sensor' FROM generate_series(1,4) g;
INSERT INTO space (space_id,name,slug,kind,capacity,timezone,opening_hours,color,boundary_version,occupancy_low,occupancy_high,occupancy_hysteresis,public_data_enabled,status,created_at,updated_at)
  SELECT CASE WHEN g = 1 THEN '${M}'::uuid ELSE gen_random_uuid() END, '${TAG} ' || g,
         CASE WHEN g = 1 THEN '${slug()}' ELSE translate(substr(md5(g::text || clock_timestamp()::text), 1, 10), '0189', 'abcd') END,
         'court',10,'America/Lima','{}','#336699',0,0.40,0.80,0.05,false,'draft',now(),now() FROM generate_series(1,1250) g;
INSERT INTO space_variable (space_id,variable_id,enabled,thresholds,created_at)
  SELECT s.space_id, v.variable_id, true, '{}', now() FROM space s CROSS JOIN variable_catalog v
   WHERE s.name LIKE '${TAG}%' AND (v.code IN ('temperature','relative_humidity','uv_index','occupancy') OR v.code LIKE 'zz_acc_%');
INSERT INTO space_state (space_id,variable_id,value,category,ts,updated_at)
  SELECT space_id, variable_id, 20, NULL, now(), now() FROM space_variable WHERE space_id IN (SELECT space_id FROM space WHERE name LIKE '${TAG}%');
INSERT INTO node (node_id,thing_name,hardware_model,has_camera,is_emulated,status,agent_version,config_version,created_at,updated_at)
  VALUES ('${N0}','${N0}','${TAG}-model',false,true,'provisioned','0.0.0',0,now(),now());
INSERT INTO reading_minute (space_id,variable_id,ts,mean,min,max,n,node_id,msg_id,ts_skewed,ingested_at)
  SELECT '${M}', v.variable_id, g, 20, 20, 20, 1, '${N0}', gen_random_uuid(), false, now()
    FROM ${VARS} v(variable_id), generate_series(date_trunc('minute', now()) - interval '31 days', date_trunc('minute', now()) - interval '1 minute', interval '1 minute') g;
INSERT INTO reading_hour (space_id,variable_id,hour,sum,min,max,mean,n,computed_at)
  SELECT '${M}', v.variable_id, g, 1200, 20, 20, 20, 60, now()
    FROM ${VARS} v(variable_id), generate_series(date_trunc('hour', now()) - interval '60 days', date_trunc('hour', now()) - interval '1 hour', interval '1 hour') g;
CREATE TEMP TABLE acc_nd AS SELECT gen_random_uuid() AS node_id, g - 1 AS i FROM generate_series(1,10000) g;
INSERT INTO node (node_id,thing_name,hardware_model,has_camera,is_emulated,status,agent_version,config_version,created_at,updated_at)
  SELECT node_id, node_id::text, '${TAG}-model', false, true, 'provisioned', '0.0.0', 0, now(), now() FROM acc_nd;
INSERT INTO node_assignment (node_assignment_id,node_id,space_id,valid,created_at)
  SELECT gen_random_uuid(), d.node_id, s.space_id,
         CASE WHEN d.i / 1250 = 7 AND d.i % 1250 < 500 THEN tstzrange(timestamptz '2030-01-01+00' + (d.i / 1250) * interval '1 day', NULL)
              ELSE tstzrange(timestamptz '2030-01-01+00' + (d.i / 1250) * interval '1 day', timestamptz '2030-01-01+00' + (d.i / 1250 + 1) * interval '1 day') END, now()
    FROM acc_nd d JOIN (SELECT space_id, row_number() OVER (ORDER BY space_id) - 1 AS k FROM space WHERE name LIKE '${TAG}%') s ON s.k = d.i % 1250;
INSERT INTO command (command_id,node_id,space_id,kind,class,params,state,attempts,origin_kind,origin_id,created_at,expires_at,sent_at,finished_at)
  SELECT gen_random_uuid(), d.node_id, NULL, 'acc', 'interactive', '{}', CASE WHEN d.i % 20 = 0 THEN 'sent' ELSE 'succeeded' END, 0, 'user', gen_random_uuid(),
         now() - d.i * interval '1 second', now() + interval '60 seconds', now(), CASE WHEN d.i % 20 = 0 THEN NULL ELSE now() END FROM acc_nd d;
ANALYZE space_state; ANALYZE reading_minute; ANALYZE reading_hour; ANALYZE node_assignment; ANALYZE command; ANALYZE node;
SELECT (SELECT count(*) FROM reading_minute WHERE space_id = '${M}') || '|' || (SELECT count(*) FROM node_assignment WHERE node_id IN (SELECT node_id FROM acc_nd));`);
  assert.equal(seed.status, 0, `no se pudo construir el juego sintético:\n${seed.err.split("\n").slice(0, 8).join("\n")}`);
  assert.match(seed.out, /^357120\|10000$/m, "el juego sintético debe tener 357 120 filas de reading_minute y 10 000 asignaciones");
});

after(() => { run(CLEANUP); });

type PlanNode = Record<string, any>;
function plan(sql: string): PlanNode[] {
  const r = run(`EXPLAIN (FORMAT JSON) ${sql}`);
  assert.equal(r.status, 0, `EXPLAIN falló: ${r.err.split("\n")[0]}`);
  const out: PlanNode[] = [];
  const walk = (n: PlanNode) => { out.push(n); for (const c of n.Plans ?? []) walk(c); };
  walk(JSON.parse(r.out)[0].Plan);
  return out;
}
const indexNames = (nodes: PlanNode[]) => [...new Set(nodes.filter((n) => n["Relation Name"] !== "variable_catalog").map((n) => n["Index Name"]).filter(Boolean))] as string[];
const relations = (nodes: PlanNode[]) => [...new Set(nodes.map((n) => n["Relation Name"]).filter(Boolean))] as string[];
const quoted = (xs: string[]) => xs.map((x) => `'${x}'`).join(",") || "''";
function primaryOnly(names: string[]): boolean {
  const r = run(`SELECT bool_and(i.indisprimary) FROM pg_index i JOIN pg_class c ON c.oid = i.indexrelid WHERE c.relname IN (${quoted(names)});`);
  return r.out.trim() === "t";
}
const noSeqScan = (nodes: PlanNode[], why: string) => assert.deepEqual(nodes.filter((n) => /Seq Scan/.test(n["Node Type"])).map((n) => n["Relation Name"]), [], `${why}: el plan recorre una tabla completa`);
const iso = (d: Date) => `'${d.toISOString()}'`;
const V = `(SELECT variable_id FROM variable_catalog WHERE code = 'temperature')`;

test("SPEC-001 R10 · AP-01 · el estado actual de un espacio se resuelve por la PK de space_state", () => {
  const p = plan(`SELECT * FROM space_state WHERE space_id = '${M}'`);
  noSeqScan(p, "AP-01");
  assert.deepEqual(relations(p), ["space_state"]);
  assert.ok(primaryOnly(indexNames(p)) && indexNames(p).length > 0, `AP-01 debe usar la PK; índices: ${indexNames(p)}`);
});

test("SPEC-001 R10 · AP-03 · la serie por minuto de 48 h usa la PK y recorre como máximo 2 particiones", () => {
  const now = new Date(), from = new Date(now.getTime() - 48 * 3600_000);
  const p = plan(`SELECT ts, mean FROM reading_minute WHERE space_id = '${M}' AND variable_id = ${V} AND ts >= ${iso(from)} AND ts < ${iso(now)}`);
  noSeqScan(p, "AP-03");
  const parts = relations(p);
  assert.ok(parts.length >= 1 && parts.length <= 2, `AP-03 recorre ${parts.length} particiones: ${parts}`);
  assert.ok(primaryOnly(indexNames(p)) && indexNames(p).length > 0, `AP-03 debe usar la PK; índices: ${indexNames(p)}`);
});

test("SPEC-001 R10 · AP-04 · la serie por hora de 31 días usa la PK de reading_hour", () => {
  const now = new Date(), from = new Date(now.getTime() - 31 * 86400_000);
  const p = plan(`SELECT hour, mean FROM reading_hour WHERE space_id = '${M}' AND variable_id = ${V} AND hour >= ${iso(from)} AND hour < ${iso(now)}`);
  noSeqScan(p, "AP-04");
  assert.ok(primaryOnly(indexNames(p)) && indexNames(p).length > 0, `AP-04 debe usar la PK; índices: ${indexNames(p)}`);
});

test("SPEC-001 R10 · AP-06 · la inserción idempotente usa la PK natural como árbitro del ON CONFLICT", () => {
  const p = plan(`INSERT INTO reading_minute (space_id,variable_id,ts,mean,min,max,n,node_id,msg_id,ts_skewed,ingested_at)
    VALUES ('${M}',${V},date_trunc('minute', now()),20,20,20,1,'${N0}','${uuid()}',false,now())
    ON CONFLICT (space_id, variable_id, ts) DO UPDATE SET mean = EXCLUDED.mean, ts_skewed = EXCLUDED.ts_skewed
    WHERE reading_minute.ts_skewed AND NOT EXCLUDED.ts_skewed`);
  const arbiters = p.flatMap((n) => n["Conflict Arbiter Indexes"] ?? []) as string[];
  assert.ok(arbiters.length > 0, "el plan no declara índice árbitro de ON CONFLICT");
  assert.ok(primaryOnly(arbiters), `el árbitro debe ser la PK natural; árbitros: ${arbiters}`);
});

test("SPEC-001 R10 · AP-07 · el recálculo de la hora desde sus minutos usa la PK de reading_minute", () => {
  const h = new Date(Math.floor(Date.now() / 3600_000) * 3600_000 - 3600_000 * 5);
  const p = plan(`SELECT count(*), sum(mean) FROM reading_minute WHERE space_id = '${M}' AND variable_id = ${V} AND ts >= ${iso(h)} AND ts < ${iso(new Date(h.getTime() + 3600_000))}`);
  noSeqScan(p, "AP-07");
  assert.ok(primaryOnly(indexNames(p)) && indexNames(p).length > 0, `AP-07 debe usar la PK; índices: ${indexNames(p)}`);
});

test("SPEC-001 R10 · AP-08 · el espacio vigente de un nodo usa ix_node_assignment_open", () => {
  const node = scalar(`SELECT node_id FROM node_assignment WHERE upper_inf(valid) AND node_id IN (SELECT node_id FROM node WHERE hardware_model = '${TAG}-model') LIMIT 1;`);
  assert.match(node, /^[0-9a-f-]{36}$/, "el juego debe tener asignaciones abiertas");
  const p = plan(`SELECT space_id FROM node_assignment WHERE node_id = '${node}' AND upper_inf(valid)`);
  assert.deepEqual(indexNames(p), ["ix_node_assignment_open"]);
});

test("SPEC-001 R10 · AP-16 · las órdenes pendientes de un nodo usan ix_command_pending", () => {
  const node = scalar(`SELECT node_id FROM command WHERE state = 'sent' AND kind = 'acc' LIMIT 1;`);
  assert.match(node, /^[0-9a-f-]{36}$/, "el juego debe tener órdenes pendientes");
  const p = plan(`SELECT * FROM command WHERE node_id = '${node}' AND state IN ('created','sent','received','executing') ORDER BY created_at`);
  assert.deepEqual(indexNames(p), ["ix_command_pending"]);
});

test("SPEC-001 R10 · lista cerrada: todo índice del esquema figura en data-model y todo índice del documento existe", () => {
  const doc = readFileSync(join(import.meta.dirname, "..", "..", "..", "docs", "architecture", "data-model.md"), "utf-8");
  const documented = new Set([...doc.matchAll(/`((?:uq|ix|brin|ex)_[a-z0-9_]+)/g)].map((m) => m[1]));
  const r = run(`SELECT c.relname FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace JOIN pg_index i ON i.indexrelid = c.oid
                  WHERE n.nspname = 'public' AND c.relkind IN ('i','I') AND NOT c.relispartition AND NOT i.indisprimary
                    AND i.indrelid::regclass::text <> 'flyway_schema_history';`);
  assert.equal(r.status, 0, r.err);
  const actual = new Set(r.out.split("\n").map((s) => s.trim()).filter(Boolean));
  const extra = [...actual].filter((x) => !documented.has(x));
  const missing = [...documented].filter((x) => !actual.has(x));
  assert.deepEqual(extra, [], "índices del esquema que no están en data-model");
  assert.deepEqual(missing, [], "índices de data-model que no existen en el esquema");
});
