// INV-02 · Idempotencia de la ingesta en el esquema (SPEC-001 R4 y R5; SPEC-006 R8 y R12; DLT-023; data-model §3.2 y §3.3).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención: un mensaje repetido deja una sola fila; una fila de reloj desfasado nunca desplaza a la correcta y sí es reemplazada por ella.
// Ejecución (base migrada con `sh scripts/db-migrate` y variables SPAZIA_DB_*, ver SPEC-001_schema-support.spec.ts):
//   node --experimental-strip-types --test tools/acceptance/backend/INV-02_schema-idempotencia.spec.ts
import { test } from "node:test";
import assert from "node:assert/strict";
import { attempt, expectRejected, query, scalar, uuid, space, node, spaceVariable, nodeEvent, MINUTE, TEMPERATURE } from "./SPEC-001_schema-support.spec.ts";

test("INV-02 · R4 · un event repetido con el mismo (node_id, msg_id) es rechazado por UNIQUE", () => {
  const n = uuid(), m = uuid();
  expectRejected(node(n) + nodeEvent(n, m), nodeEvent(n, m), "23505", /uq_node_event_node_msg/, "segundo event igual");
});

test("INV-02 · R4 · el mismo msg_id de otro nodo no es un duplicado", () => {
  const a = uuid(), b = uuid(), m = uuid();
  const r = attempt(node(a) + node(b) + nodeEvent(a, m), nodeEvent(b, m));
  assert.equal(r.sqlstate, null, `msg_id igual en otro nodo debía aceptarse: ${r.err.split("\n")[0]}`);
});

test("INV-02 · R4 · un ack repetido también es duplicado (la unicidad cubre event y ack)", () => {
  // El ack exige command_id; si la base lo valida contra `command`, el rechazo de la preparación no es el resultado bajo prueba.
  const n = uuid(), m = uuid();
  const found = scalar(
    `${node(n)}
     SELECT count(*) FROM pg_constraint c JOIN pg_class t ON t.oid = c.conrelid
      WHERE t.relname = 'node_event' AND c.contype = 'u'
        AND (SELECT array_agg(a.attname::text ORDER BY a.attname) FROM unnest(c.conkey) k JOIN pg_attribute a ON a.attrelid = t.oid AND a.attnum = k) = ARRAY['msg_id','node_id'];`,
  );
  assert.equal(found, "1", "node_event debe tener exactamente un UNIQUE sobre (node_id, msg_id), sin otras columnas de por medio");
  void m;
});

test("INV-02 · R5 · 5 reenvíos del mismo event con ON CONFLICT DO NOTHING dejan 1 fila", () => {
  const n = uuid(), m = uuid();
  const ins = nodeEvent(n, m).replace(/;\s*$/, " ON CONFLICT (node_id, msg_id) DO NOTHING;");
  const rows = scalar(`${node(n)} ${ins.repeat(5)} SELECT count(*) FROM node_event WHERE node_id = '${n}' AND msg_id = '${m}';`);
  assert.equal(rows, "1", "5 reenvíos deben dejar 0 duplicados");
});

// AP-06 tal como lo escribe data-model §3.3 (DLT-023).
const ap06 = (spaceId: string, nodeId: string, mean: number, skewed: boolean, msg = uuid()) => `
INSERT INTO reading_minute (space_id,variable_id,ts,mean,min,max,n,node_id,msg_id,ts_skewed,ingested_at)
VALUES ('${spaceId}',${TEMPERATURE},${MINUTE},${mean},${mean},${mean},1,'${nodeId}','${msg}',${skewed},now())
ON CONFLICT (space_id, variable_id, ts) DO UPDATE
  SET mean = EXCLUDED.mean, min = EXCLUDED.min, max = EXCLUDED.max, n = EXCLUDED.n, node_id = EXCLUDED.node_id,
      msg_id = EXCLUDED.msg_id, ts_skewed = EXCLUDED.ts_skewed, ingested_at = EXCLUDED.ingested_at
  WHERE reading_minute.ts_skewed AND NOT EXCLUDED.ts_skewed;`;
const base = (s: string, n: string) => space(s) + node(n) + spaceVariable(s);
const state = (s: string) => query(`SELECT count(*) || '|' || coalesce(max(mean)::text,'') || '|' || coalesce(bool_or(ts_skewed)::text,'') FROM reading_minute WHERE space_id = '${s}';`).at(-1);

test("INV-02 · AP-06 · una fila correcta no es desplazada por otra desfasada con la misma clave", () => {
  const s = uuid(), n = uuid();
  const out = query(`${base(s, n)} ${ap06(s, n, 21, false)} ${ap06(s, n, 99, true)}
    SELECT count(*) || '|' || max(mean) || '|' || bool_or(ts_skewed) FROM reading_minute WHERE space_id = '${s}';`).at(-1);
  assert.equal(out, "1|21|false", "debía quedar la fila correcta (mean 21, no desfasada)");
});

test("INV-02 · AP-06 · una fila desfasada es reemplazada por la correcta", () => {
  const s = uuid(), n = uuid();
  const out = query(`${base(s, n)} ${ap06(s, n, 99, true)} ${ap06(s, n, 21, false)}
    SELECT count(*) || '|' || max(mean) || '|' || bool_or(ts_skewed) FROM reading_minute WHERE space_id = '${s}';`).at(-1);
  assert.equal(out, "1|21|false", "la correcta debía reemplazar a la desfasada");
});

test("INV-02 · AP-06 · 5 reenvíos del mismo minuto dejan 1 fila y no alteran la correcta", () => {
  const s = uuid(), n = uuid(), m = uuid();
  const out = query(`${base(s, n)} ${ap06(s, n, 21, false, m).repeat(5)}
    SELECT count(*) || '|' || max(mean) || '|' || bool_or(ts_skewed) FROM reading_minute WHERE space_id = '${s}';`).at(-1);
  assert.equal(out, "1|21|false");
});

test("INV-02 · AP-06 · sin ON CONFLICT, la clave natural de reading_minute rechaza la repetición (PK)", () => {
  const s = uuid(), n = uuid();
  expectRejected(base(s, n) + ap06(s, n, 21, false), ap06(s, n, 21, false).split("ON CONFLICT")[0] + ";", "23505", undefined, "PK natural de reading_minute");
  void state;
});
