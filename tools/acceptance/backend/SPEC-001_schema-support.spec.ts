// Soporte de los escenarios protegidos del esquema (LOTE-F1-02). No es un escenario: lo importan los *.spec.ts.
// Conexión: variables SPAZIA_DB_HOST (127.0.0.1), SPAZIA_DB_PORT (5432), SPAZIA_DB_NAME, SPAZIA_DB_USER, SPAZIA_DB_PASSWORD.
// El usuario debe poder insertar y crear objetos (dueño o administrador de la base local), porque los escenarios
// preparan sus propios datos. Si SPAZIA_DB_CONTAINER está definida, psql corre dentro de ese contenedor (docker exec);
// si no, usa `psql` del PATH o el que indique PSQL. La base debe estar migrada con `sh scripts/db-migrate`.
import { spawn, spawnSync } from "node:child_process";
import { randomUUID, randomBytes } from "node:crypto";
import assert from "node:assert/strict";

const env = process.env;
const DB = {
  host: env.SPAZIA_DB_HOST ?? "127.0.0.1",
  port: env.SPAZIA_DB_PORT ?? "5432",
  name: env.SPAZIA_DB_NAME ?? "spazia",
  user: env.SPAZIA_DB_USER ?? "spazia",
  password: env.SPAZIA_DB_PASSWORD ?? "",
};

export type Run = { status: number | null; out: string; err: string };

function command(): { cmd: string; args: string[]; env: NodeJS.ProcessEnv } {
  const base = ["-X", "-q", "-A", "-t", "-v", "ON_ERROR_STOP=1", "-f", "-"];
  if (env.SPAZIA_DB_CONTAINER) {
    return {
      cmd: "docker",
      args: ["exec", "-i", "-e", `PGPASSWORD=${DB.password}`, env.SPAZIA_DB_CONTAINER, "psql", "-U", DB.user, "-d", DB.name, ...base],
      env,
    };
  }
  return {
    cmd: env.PSQL ?? "psql",
    args: ["-h", DB.host, "-p", DB.port, "-U", DB.user, "-d", DB.name, ...base],
    env: { ...env, PGPASSWORD: DB.password },
  };
}

/** Ejecuta un guion SQL completo por la entrada estándar de psql. */
export function run(script: string): Run {
  const c = command();
  const r = spawnSync(c.cmd, c.args, { input: script, encoding: "utf-8", env: c.env, maxBuffer: 64 * 1024 * 1024 });
  if (r.error) assert.fail(`no se pudo ejecutar psql (${c.cmd}): ${r.error.message}`);
  return { status: r.status, out: r.stdout, err: r.stderr };
}

/** Versión asíncrona, para lanzar sesiones concurrentes. */
export function runAsync(script: string): Promise<Run> {
  const c = command();
  return new Promise((resolve) => {
    const p = spawn(c.cmd, c.args, { env: c.env });
    let out = "", err = "";
    p.stdout.on("data", (b) => (out += b));
    p.stderr.on("data", (b) => (err += b));
    p.on("error", (e) => resolve({ status: -1, out, err: String(e) }));
    p.on("close", (status) => resolve({ status, out, err }));
    p.stdin.end(script);
  });
}

/** Ejecuta `script` dentro de una transacción que siempre se revierte; devuelve las líneas de salida. Falla si el SQL falla. */
export function query(script: string): string[] {
  const r = run(`BEGIN;\n${script}\nROLLBACK;\n`);
  assert.equal(r.status, 0, `el SQL de preparación o consulta falló:\n${r.err.split("\n").slice(0, 8).join("\n")}`);
  return r.out.split("\n").map((l) => l.trim()).filter(Boolean);
}

/** Valor escalar de la última fila de salida de `query`. */
export const scalar = (script: string): string => query(script).at(-1) ?? "";

export type Attempt = { sqlstate: string | null; err: string };
/**
 * Prepara `setup` (debe tener éxito) y luego intenta `statement`, siempre dentro de una transacción revertida.
 * Devuelve el SQLSTATE del error de `statement` (null si tuvo éxito) y el texto del error.
 */
export function attempt(setup: string, statement: string): Attempt {
  const r = run(
    `\\set VERBOSITY verbose\nBEGIN;\n${setup}\n\\echo @@SETUP_OK\n\\set ON_ERROR_STOP off\n${statement}\n\\set ON_ERROR_STOP on\nROLLBACK;\n`,
  );
  assert.ok(r.out.includes("@@SETUP_OK"), `la preparación del escenario falló (no es el resultado bajo prueba):\n${r.err.split("\n").slice(0, 8).join("\n")}`);
  const m = r.err.match(/ERROR:\s+([0-9A-Z]{5}):/);
  return { sqlstate: m ? m[1] : null, err: r.err };
}

export function expectRejected(setup: string, statement: string, sqlstate: string, constraint?: RegExp | string, why = "") {
  const a = attempt(setup, statement);
  assert.equal(a.sqlstate, sqlstate, `${why} debía rechazarse con ${sqlstate}; obtuvo ${a.sqlstate ?? "éxito"}`);
  if (constraint) assert.match(a.err, constraint instanceof RegExp ? constraint : new RegExp(constraint), `${why} nombre de la restricción`);
}

export function expectAccepted(setup: string, statement: string, why = "") {
  const a = attempt(setup, statement);
  assert.equal(a.sqlstate, null, `${why} debía aceptarse; error ${a.sqlstate}: ${a.err.split("\n")[0]}`);
}

// ---------- datos de apoyo (todos con identificadores únicos; ninguno depende de datos previos salvo la semilla técnica) ----------
export const uuid = (): string => randomUUID();
const B32 = "abcdefghijklmnopqrstuvwxyz234567";
export const slug = (): string => Array.from(randomBytes(10), (b) => B32[b % 32]).join("");

export function space(id: string, extra: Partial<Record<string, string>> = {}): string {
  const v = { name: `'acc ${id.slice(0, 8)}'`, slug: `'${slug()}'`, status: "'draft'", ...extra };
  return `INSERT INTO space (space_id,name,slug,kind,capacity,timezone,opening_hours,color,boundary_version,occupancy_low,occupancy_high,occupancy_hysteresis,public_data_enabled,status,created_at,updated_at)
 VALUES ('${id}',${v.name},${v.slug},'court',10,'America/Lima','{}','#336699',0,0.40,0.80,0.05,false,${v.status},now(),now());`;
}
export function node(id: string, thing: string = id): string {
  return `INSERT INTO node (node_id,thing_name,hardware_model,has_camera,is_emulated,status,agent_version,config_version,created_at,updated_at)
 VALUES ('${id}','${thing}','acc-model',false,true,'provisioned','0.0.0',0,now(),now());`;
}
export const TEMPERATURE = `(SELECT variable_id FROM variable_catalog WHERE code = 'temperature')`;
export function spaceVariable(spaceId: string, variableExpr = TEMPERATURE): string {
  return `INSERT INTO space_variable (space_id,variable_id,enabled,thresholds,created_at) VALUES ('${spaceId}',${variableExpr},true,'{}',now());`;
}
export function assignment(nodeId: string, spaceId: string, valid: string, lat = "NULL", lon = "NULL"): string {
  return `INSERT INTO node_assignment (node_assignment_id,node_id,space_id,valid,location_lat,location_lon,created_at)
 VALUES ('${uuid()}','${nodeId}','${spaceId}',${valid},${lat},${lon},now());`;
}
export function nodeEvent(nodeId: string, msgId: string, kind = "node_started", type = "event", receivedAt = "now()"): string {
  return `INSERT INTO node_event (node_event_id,node_id,msg_id,message_type,kind,payload,sent_at,received_at,ts_skewed)
 VALUES ('${uuid()}','${nodeId}','${msgId}','${type}','${kind}','{}',${receivedAt},${receivedAt},false);`;
}
export const MINUTE = `date_trunc('minute', now())`;

/** Cuenta simple. */
export const count = (sql: string): number => Number(scalar(sql));
