// SPEC-001 R1, R2, R13 · SPEC-006 R41 · NOT NULL y CHECK del esquema (X-03, INV-03, CAMBIO-004; data-model §3, §6).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Ejecución: node --experimental-strip-types --test tools/acceptance/backend/SPEC-001_schema-not-null-check.spec.ts
import { test } from "node:test";
import assert from "node:assert/strict";
import { expectRejected, expectAccepted, scalar, uuid, space, node, spaceVariable, MINUTE, TEMPERATURE } from "./SPEC-001_schema-support.spec.ts";

const TABLES = `FROM pg_class c JOIN pg_namespace n ON n.oid = c.relnamespace
  WHERE n.nspname = 'public' AND c.relkind IN ('r','p') AND NOT c.relispartition AND c.relname <> 'flyway_schema_history'`;

test("SPEC-001 R1 · el esquema tiene 47 tablas de dominio (sin contar particiones ni el historial de Flyway)", () => {
  assert.equal(scalar(`SELECT count(*) ${TABLES};`), "47");
});

test("SPEC-001 R2 · X-03 · space_id es NOT NULL en toda tabla salvo command, scheduled_task y audit_log", () => {
  const nullable = scalar(`SELECT coalesce(string_agg(c.relname, ',' ORDER BY c.relname), '(ninguna)')
    FROM pg_attribute a JOIN pg_class c ON c.oid = a.attrelid JOIN pg_namespace n ON n.oid = c.relnamespace
    WHERE n.nspname = 'public' AND c.relkind IN ('r','p') AND NOT c.relispartition
      AND a.attname = 'space_id' AND NOT a.attnotnull AND NOT a.attisdropped;`);
  assert.equal(nullable, "audit_log,command,scheduled_task");
});

test("SPEC-001 R2 · toda columna status o state tiene un CHECK", () => {
  const sin = scalar(`SELECT coalesce(string_agg(c.relname || '.' || a.attname, ', ' ORDER BY c.relname), '(ninguna)')
    FROM pg_attribute a JOIN pg_class c ON c.oid = a.attrelid JOIN pg_namespace n ON n.oid = c.relnamespace
    WHERE n.nspname = 'public' AND c.relkind IN ('r','p') AND NOT c.relispartition AND a.attname IN ('status','state') AND NOT a.attisdropped
      AND NOT EXISTS (SELECT 1 FROM pg_constraint k WHERE k.conrelid = c.oid AND k.contype = 'c' AND a.attnum = ANY (k.conkey));`);
  assert.equal(sin, "(ninguna)", "columnas status/state sin CHECK");
});

const slot = (s: string, status: string, spaceExpr = `'${s}'`) =>
  `INSERT INTO calendar_slot (calendar_slot_id,space_id,slot,kind,status,created_at,updated_at)
   VALUES ('${uuid()}',${spaceExpr},tstzrange(now(), now() + interval '1 hour'),'closure','${status}',now(),now());`;

test("SPEC-001 R2 · X-03 · una franja sin space_id es 23502 y con status fuera del conjunto es 23514", () => {
  const s = uuid();
  expectRejected(space(s), slot(s, "active", "NULL"), "23502", /space_id/, "calendar_slot sin space_id");
  expectRejected(space(s), slot(s, "bogus"), "23514", /ck_calendar_slot_status/, "status inválido");
  expectAccepted(space(s), slot(s, "active"), "franja válida");
});

test("SPEC-001 R2 · el estado de space y de node solo admite el conjunto declarado", () => {
  expectRejected("", space(uuid(), { status: "'bogus'" }), "23514", /ck_space_status/, "space.status");
  expectRejected("", node(uuid()).replace("'provisioned'", "'bogus'"), "23514", /ck_node_status/, "node.status");
});

const reading = (s: string, mean: string, n: number) =>
  `INSERT INTO reading_minute (space_id,variable_id,ts,mean,min,max,n,node_id,msg_id,ts_skewed,ingested_at)
   VALUES ('${s}',${TEMPERATURE},${MINUTE},${mean},${mean},${mean},${n},'${uuid()}','${uuid()}',false,now());`;

test("INV-03 · un minuto con n > 0 no admite medias nulas; con n = 0 son nulas («sin dato», nunca 0)", () => {
  const s = uuid(), setup = space(s) + spaceVariable(s);
  expectRejected(setup, reading(s, "NULL", 3), "23514", /ck_reading_minute_n/, "mean nula con n = 3");
  expectAccepted(setup, reading(s, "NULL", 0), "mean nula con n = 0");
  expectRejected(setup, reading(s, "21.5", -1), "23514", undefined, "n negativo");
});

test("INV-03/INV-18 · reading_hour: n y sum son obligatorios y las medias nulas solo con n = 0", () => {
  const s = uuid(), setup = space(s) + spaceVariable(s);
  const hour = (sum: string, mean: string, n: string) =>
    `INSERT INTO reading_hour (space_id,variable_id,hour,sum,min,max,mean,n,computed_at)
     VALUES ('${s}',${TEMPERATURE},date_trunc('hour', now()),${sum},${mean},${mean},${mean},${n},now());`;
  expectRejected(setup, hour("NULL", "21", "1"), "23502", /sum/, "sum nulo");
  expectRejected(setup, hour("21", "21", "NULL"), "23502", /"n"|\bn\b/, "n nulo");
  expectRejected(setup, hour("0", "NULL", "2"), "23514", undefined, "mean nula con n = 2");
  expectAccepted(setup, hour("0", "NULL", "0"), "mean nula con n = 0");
});

test("SPEC-001 R13 · occupancy_count: count nulo solo con calidad skipped o error; nunca 0 por ausencia", () => {
  const s = uuid(), z = uuid();
  const setup = space(s) + `INSERT INTO zone (zone_id,space_id,name,version,polygon_px,active,created_at) VALUES ('${z}','${s}','z',1,'[]',true,now());`;
  const occ = (count: string, quality: string, skip = "NULL") =>
    `INSERT INTO occupancy_count (space_id,zone_id,ts,count,count_low,count_high,quality,skip_reason,config_version,zone_version,node_id,msg_id,ts_skewed,ingested_at)
     VALUES ('${s}','${z}',${MINUTE},${count},NULL,NULL,'${quality}',${skip},1,1,'${uuid()}','${uuid()}',false,now());`;
  expectRejected(setup, occ("NULL", "ok"), "23514", /ck_occupancy_count_null/, "count nulo con calidad ok");
  expectRejected(setup, occ("4", "skipped", "'night'"), "23514", /ck_occupancy_count_null/, "count presente con skipped");
  expectAccepted(setup, occ("NULL", "skipped", "'night'"), "skipped sin count");
  expectAccepted(setup, occ("4", "ok"), "ok con count");
});

// SPEC-006 R41 · CAMBIO-004: ck_node_event_kind. Vocabulario de `code` de event.v1 (02 §8.3 y 03 D-05) y estados de ack.v1.
const EVENT_KINDS = ["node_started", "sensor_fault", "camera_fault", "queue_high", "storage_low", "temperature_high", "throttling", "time_unsynced", "deploy_failed", "threshold_crossed"];

const ev = (n: string, kind: string, type = "event", command = "NULL") =>
  `INSERT INTO node_event (node_event_id,node_id,msg_id,message_type,kind,payload,command_id,sent_at,received_at,ts_skewed)
   VALUES ('${uuid()}','${n}','${uuid()}','${type}','${kind}','{}',${command},now(),now(),false);`;

test("SPEC-006 R41 · un event acepta los 10 códigos de event.v1", () => {
  const n = uuid();
  for (const k of EVENT_KINDS) expectAccepted(node(n), ev(n, k), `event ${k}`);
});

test("SPEC-006 R41 · un event con un kind fuera del vocabulario, o con un estado de ack, se rechaza con 23514", () => {
  const n = uuid();
  for (const k of ["no_existe", "received", "succeeded"]) expectRejected(node(n), ev(n, k), "23514", /ck_node_event_kind/, `event ${k}`);
});

test("SPEC-006 R41 · un ack con un kind de evento se rechaza con 23514 antes que cualquier FK", () => {
  const n = uuid();
  for (const k of ["node_started", "no_existe"]) expectRejected(node(n), ev(n, k, "ack", `'${uuid()}'`), "23514", /ck_node_event_kind/, `ack ${k}`);
});
