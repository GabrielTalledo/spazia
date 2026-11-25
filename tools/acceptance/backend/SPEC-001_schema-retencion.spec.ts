// SPEC-001 R9 · SPEC-006 R38 y R39 · Retención: mantenimiento de particiones y purga por lotes (DLT-025; data-model §5).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Intención: la retención de tablas particionadas borra particiones enteras (nunca filas) y mantiene las futuras;
// la de las tablas de bajo volumen purga en lotes de 1000 filas como máximo sin tocar lo vigente ni romper la unicidad.
// Ejecución: node --experimental-strip-types --test tools/acceptance/backend/SPEC-001_schema-retencion.spec.ts
import { test, after } from "node:test";
import assert from "node:assert/strict";
import { run, query, scalar, attempt, uuid, node, space, spaceVariable, TEMPERATURE } from "./SPEC-001_schema-support.spec.ts";

// Tablas particionadas de data-model §5 y, si la hay, una inserción de una fila por partición (ts = {T}) para comprobar que no se borran filas.
const PARTITIONED: Record<string, string | null> = {
  reading_minute: `INSERT INTO reading_minute (space_id,variable_id,ts,mean,min,max,n,node_id,msg_id,ts_skewed,ingested_at)
    SELECT '{S}',${TEMPERATURE},{T},20,20,20,1,'{N}',gen_random_uuid(),false,now() FROM {SERIES}`,
  reading_hour: `INSERT INTO reading_hour (space_id,variable_id,hour,sum,min,max,mean,n,computed_at)
    SELECT '{S}',${TEMPERATURE},{T},20,20,20,20,1,now() FROM {SERIES}`,
  node_heartbeat: `INSERT INTO node_heartbeat (node_id,ts,msg_id,uptime_s,cpu_pct,mem_pct,disk_pct,soc_temp_c,throttled,queue_depth,link_type,agent_version,config_version,ingested_at)
    SELECT '{N}',{T},gen_random_uuid(),1,1,1,1,40,false,0,'wifi','0.0.0',0,now() FROM {SERIES}`,
  occupancy_hour: null,
  occupancy_count: null,
  app_log: null,
  audit_log: null,
};

test("SPEC-006 R38 · cada tabla particionada de data-model §5 está registrada en pg_partman sin partición por defecto", () => {
  for (const t of Object.keys(PARTITIONED)) {
    assert.equal(scalar(`SELECT count(*) FROM partman.part_config WHERE parent_table = 'public.${t}';`), "1", `${t} sin configuración de pg_partman`);
    assert.equal(
      scalar(`SELECT count(*) FROM pg_inherits i JOIN pg_class p ON p.oid = i.inhparent JOIN pg_class c ON c.oid = i.inhrelid
              WHERE p.relname = '${t}' AND pg_get_expr(c.relpartbound, c.oid) = 'DEFAULT';`),
      "0", `${t} no debe tener partición por defecto`);
    assert.equal(scalar(`SELECT retention_keep_table FROM partman.part_config WHERE parent_table = 'public.${t}';`), "f", `${t}: la retención debe borrar la tabla`);
  }
});

for (const [t, insert] of Object.entries(PARTITIONED)) {
  test(`SPEC-001 R9 · ${t}: el mantenimiento borra solo particiones enteras y conserva las futuras`, () => {
    const s = uuid(), n = uuid();
    // Intervalo y retención se leen de la configuración (no se suponen); se crean particiones desde «retención + 3 intervalos» atrás.
    const series = `generate_series(date_trunc(u.unit, now() - u.ret - 3 * u.step), date_trunc(u.unit, now()), u.step) AS g(t)`;
    const rows = insert
      ? insert.replaceAll("{S}", s).replaceAll("{N}", n).replaceAll("{T}", "g.t + interval '1 hour'").replaceAll("{SERIES}", `u, ${series}`)
      : "SELECT 1";
    const out = query(`
      ${space(s)} ${node(n)} ${spaceVariable(s)}
      CREATE FUNCTION public.acc_no_delete() RETURNS trigger LANGUAGE plpgsql AS $f$ BEGIN RAISE EXCEPTION 'acc: DELETE sobre %', TG_TABLE_NAME; END $f$;
      CREATE TEMP TABLE acc_cfg AS
        SELECT c.partition_interval::interval AS step, c.retention::interval AS ret, c.premake,
               CASE WHEN c.partition_interval::interval >= interval '1 year' THEN 'year'
                    WHEN c.partition_interval::interval >= interval '1 month' THEN 'month' ELSE 'day' END AS unit
          FROM partman.part_config c WHERE c.parent_table = 'public.${t}';
      CREATE TRIGGER acc_no_delete BEFORE DELETE ON public.${t} FOR EACH ROW EXECUTE FUNCTION public.acc_no_delete();
      DO $$ DECLARE u record; g timestamptz; BEGIN
        SELECT * INTO u FROM acc_cfg;
        FOR g IN SELECT x FROM generate_series(date_trunc(u.unit, now() - u.ret - 3 * u.step), date_trunc(u.unit, now()), u.step) x LOOP
          BEGIN
            EXECUTE format('CREATE TABLE public.%I PARTITION OF public.${t} FOR VALUES FROM (%L) TO (%L)',
                           '${t}_p' || to_char(g, CASE u.unit WHEN 'year' THEN 'YYYY' WHEN 'month' THEN 'YYYYMM' ELSE 'YYYYMMDD' END), g, g + u.step);
          EXCEPTION WHEN OTHERS THEN NULL; -- ya existía una partición que cubre ese rango
          END;
        END LOOP;
      END $$;
      ${insert ? rows.replace("FROM u,", "FROM acc_cfg u,") + ";" : ""}
      CREATE TEMP TABLE acc_before AS SELECT count(*) AS n FROM pg_inherits WHERE inhparent = 'public.${t}'::regclass;
      SELECT partman.run_maintenance('public.${t}');
      WITH parts AS (
        SELECT substring(pg_get_expr(c.relpartbound, c.oid) from 'FROM \\(''([^'']+)''\\)')::timestamptz AS lo,
               substring(pg_get_expr(c.relpartbound, c.oid) from 'TO \\(''([^'']+)''\\)')::timestamptz AS hi
          FROM pg_inherits i JOIN pg_class c ON c.oid = i.inhrelid WHERE i.inhparent = 'public.${t}'::regclass)
      SELECT concat_ws('|',
        (SELECT count(*) FROM parts, acc_cfg WHERE hi < now() - ret),                                   -- (a) vencidas que quedan
        (SELECT (min(lo) >= now() - max(ret) - max(step))::text FROM parts, acc_cfg),                            -- (b) como máximo retención + 1 intervalo
        (SELECT (count(*) FILTER (WHERE lo > now()) >= max(premake))::text FROM parts, acc_cfg),       -- (c) al menos premake futuras
        (SELECT (b.n > (SELECT count(*) FROM parts))::text FROM acc_before b));                        -- se borró alguna partición
    `).at(-1)!;
    const [expired, maxWindow, premake, dropped] = out.split("|");
    assert.equal(expired, "0", "(a) quedan particiones con límite superior anterior a now() - retención");
    assert.equal(maxWindow, "true", "(b) se conservan más de «retención + 1 intervalo» de datos");
    assert.equal(premake, "true", "(c) faltan particiones futuras (premake)");
    assert.equal(dropped, "true", "el mantenimiento no eliminó ninguna partición vencida (la prueba no ejerció la retención)");
    // (d) ninguna sentencia DELETE: el disparador de la preparación habría abortado el guion; llegar aquí lo comprueba.
  });
}

// ---------- purga por lotes (DLT-025) ----------
const PURGED = ["node_event", "ai_call", "ai_conversation", "command", "notification", "task_run", "webhook_delivery", "user_session", "reservation", "report"];

test("SPEC-006 R39 · cada tabla de bajo volumen con purga tiene su procedimiento purge_<tabla>", () => {
  const have = scalar(`SELECT coalesce(string_agg(proname, ',' ORDER BY proname), '') FROM pg_proc WHERE prokind = 'p' AND proname LIKE 'purge\\_%';`).split(",");
  const missing = PURGED.filter((t) => !have.includes(`purge_${t}`));
  assert.deepEqual(missing, [], "tablas sin procedimiento de purga");
});

const N = uuid();
const KEEP_MSG = uuid();
after(() => {
  run(`DROP TRIGGER IF EXISTS acc_batch_log ON node_event; DROP FUNCTION IF EXISTS acc_batch_log(); DROP TABLE IF EXISTS acc_batches;
       DELETE FROM node_event WHERE node_id = '${N}'; DELETE FROM node WHERE node_id = '${N}';`);
});

test("SPEC-006 R39 · purge_node_event borra lo vencido en lotes ≤ 1000, conserva lo vigente y la unicidad sigue", () => {
  const prep = run(`
    ${node(N)}
    INSERT INTO node_event (node_event_id,node_id,msg_id,message_type,kind,payload,sent_at,received_at,ts_skewed)
      SELECT gen_random_uuid(),'${N}',gen_random_uuid(),'event','node_started','{}',now()-interval '200 days',now()-interval '200 days',false FROM generate_series(1,2500);
    INSERT INTO node_event (node_event_id,node_id,msg_id,message_type,kind,payload,sent_at,received_at,ts_skewed)
      SELECT gen_random_uuid(),'${N}',gen_random_uuid(),'event','node_started','{}',now()-interval '80 days',now()-interval '80 days',false FROM generate_series(1,69);
    INSERT INTO node_event (node_event_id,node_id,msg_id,message_type,kind,payload,sent_at,received_at,ts_skewed)
      VALUES (gen_random_uuid(),'${N}','${KEEP_MSG}','event','node_started','{}',now(),now(),false);
    CREATE TABLE acc_batches (n integer);
    CREATE FUNCTION acc_batch_log() RETURNS trigger LANGUAGE plpgsql AS $f$ BEGIN INSERT INTO acc_batches SELECT count(*) FROM old_rows; RETURN NULL; END $f$;
    CREATE TRIGGER acc_batch_log AFTER DELETE ON node_event REFERENCING OLD TABLE AS old_rows FOR EACH STATEMENT EXECUTE FUNCTION acc_batch_log();`);
  assert.equal(prep.status, 0, `preparación: ${prep.err}`);
  const purge = run(`CALL purge_node_event(1000);`);
  assert.equal(purge.status, 0, `la purga falló: ${purge.err}`);
  const stats = run(`SELECT concat_ws('|',
      (SELECT count(*) FROM node_event WHERE node_id = '${N}' AND received_at < now() - interval '90 days'),
      (SELECT count(*) FROM node_event WHERE node_id = '${N}'),
      (SELECT max(n) FROM acc_batches), (SELECT count(*) FROM acc_batches), (SELECT sum(n) FROM acc_batches));`);
  const [expired, kept, maxBatch, batches, total] = stats.out.trim().split("|").map(Number);
  assert.equal(expired, 0, "quedan filas más viejas que la retención de 90 días");
  assert.equal(kept, 70, "se borraron filas dentro de la retención (o no se conservaron las 70 vigentes)");
  assert.ok(maxBatch <= 1000, `un lote borró ${maxBatch} filas (máximo 1000)`);
  assert.ok(batches >= 3, `2500 filas vencidas deben requerir al menos 3 lotes; hubo ${batches}`);
  assert.equal(total, 2500, "el total borrado debe ser exactamente lo vencido");
  const dup = attempt("", `INSERT INTO node_event (node_event_id,node_id,msg_id,message_type,kind,payload,sent_at,received_at,ts_skewed)
    VALUES (gen_random_uuid(),'${N}','${KEEP_MSG}','event','node_started','{}',now(),now(),false);`);
  assert.equal(dup.sqlstate, "23505", "tras la purga, la unicidad (node_id, msg_id) debe seguir vigente");
});
