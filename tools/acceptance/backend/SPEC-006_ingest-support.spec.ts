// Soporte de los escenarios protegidos de la ingesta (LOTE-F1-04). No es un escenario: lo importan los *.spec.ts.
// Entorno requerido (Compose local con base nueva y emulador de SQS compatible; el núcleo migra con Flyway al arrancar):
//   SPAZIA_DB_* (administrador, ver SPEC-001_schema-support.spec.ts), SPAZIA_APP_PASSWORD y SPAZIA_OWNER_PASSWORD (roles de la aplicación),
//   SPAZIA_SQS_ENDPOINT (por defecto http://127.0.0.1:9324), JAVA_HOME (JDK 21), SPAZIA_DB_CONTAINER (solo para pausar la base).
// Ejecutar con --test-concurrency=1: los escenarios comparten la base y el tope de cortes por hora de la flota.
import { spawn, spawnSync, type ChildProcess } from "node:child_process";
import { randomBytes } from "node:crypto";
import { createServer } from "node:net";
import { join } from "node:path";
import assert from "node:assert/strict";
import { run, scalar, uuid, slug } from "./SPEC-001_schema-support.spec.ts";

export { run, scalar, uuid };
export const ROOT = join(import.meta.dirname, "..", "..", "..");
const env = process.env;
const WIN = process.platform === "win32";
export const SQS = env.SPAZIA_SQS_ENDPOINT ?? "http://127.0.0.1:9324";
export const sleep = (ms: number) => new Promise((r) => setTimeout(r, ms));

export async function waitFor<T>(what: string, fn: () => T | Promise<T>, ok: (v: T) => boolean, timeoutMs: number, everyMs = 1500): Promise<T> {
  const end = Date.now() + timeoutMs;
  let last: T = await fn();
  while (!ok(last) && Date.now() < end) { await sleep(everyMs); last = await fn(); }
  assert.ok(ok(last), `tiempo agotado esperando: ${what} (último valor: ${JSON.stringify(last)})`);
  return last;
}

// ---------- emulador de SQS (protocolo de consulta, sin firma) ----------
async function sqs(url: string, params: Record<string, string>): Promise<string> {
  let res: Response;
  try {
    res = await fetch(url, { method: "POST", headers: { "content-type": "application/x-www-form-urlencoded" }, body: new URLSearchParams(params) });
  } catch (e) {
    assert.fail(`el emulador de SQS no responde en ${url}: ${(e as Error).message} (levanta la Compose local con el emulador)`);
  }
  const text = await res.text();
  assert.ok(res.ok, `SQS ${params.Action} -> ${res.status}: ${text.slice(0, 200)}`);
  return text;
}
const tag = (xml: string, name: string) => xml.match(new RegExp(`<${name}>([^<]*)</${name}>`))?.[1] ?? "";

export type Queues = { url: string; dlqUrl: string };
/** Crea una cola de ingesta (visibilidad 60 s, maxReceiveCount 5) con su cola de fallidos; nombres únicos por ejecución. */
export async function createQueues(): Promise<Queues> {
  const base = `qa-f104-${slug().slice(0, 8)}`;
  const dlqUrl = tag(await sqs(SQS, { Action: "CreateQueue", QueueName: `${base}-dlq`, Version: "2012-11-05" }), "QueueUrl");
  const arn = (await queueAttrs(dlqUrl, "QueueArn")).QueueArn;
  const redrive = JSON.stringify({ deadLetterTargetArn: arn, maxReceiveCount: 5 });
  const url = tag(await sqs(SQS, {
    Action: "CreateQueue", QueueName: `${base}-ingest`, Version: "2012-11-05",
    "Attribute.1.Name": "VisibilityTimeout", "Attribute.1.Value": "60",
    "Attribute.2.Name": "RedrivePolicy", "Attribute.2.Value": redrive,
  }), "QueueUrl");
  assert.ok(url && dlqUrl, "el emulador no devolvió las URL de las colas");
  return { url, dlqUrl };
}
export async function queueAttrs(url: string, ...names: string[]): Promise<Record<string, string>> {
  const p: Record<string, string> = { Action: "GetQueueAttributes", Version: "2012-11-05" };
  names.forEach((n, i) => (p[`AttributeName.${i + 1}`] = n));
  const xml = await sqs(url, p);
  return Object.fromEntries([...xml.matchAll(/<Name>([^<]+)<\/Name>\s*<Value>([^<]*)<\/Value>/g)].map((m) => [m[1], m[2]]));
}
/** Mensajes totales en la cola (visibles + en vuelo + demorados). */
export async function queueTotal(url: string): Promise<number> {
  const a = await queueAttrs(url, "ApproximateNumberOfMessages", "ApproximateNumberOfMessagesNotVisible", "ApproximateNumberOfMessagesDelayed");
  return Number(a.ApproximateNumberOfMessages) + Number(a.ApproximateNumberOfMessagesNotVisible) + Number(a.ApproximateNumberOfMessagesDelayed);
}
export async function send(url: string, bodies: unknown[]): Promise<void> {
  for (let i = 0; i < bodies.length; i += 10) {
    const p: Record<string, string> = { Action: "SendMessageBatch", Version: "2012-11-05" };
    bodies.slice(i, i + 10).forEach((b, j) => {
      p[`SendMessageBatchRequestEntry.${j + 1}.Id`] = `m${j}`;
      p[`SendMessageBatchRequestEntry.${j + 1}.MessageBody`] = typeof b === "string" ? b : JSON.stringify(b);
    });
    const xml = await sqs(url, p);
    assert.ok(!xml.includes("<BatchResultErrorEntry>"), "SendMessageBatch con entradas fallidas");
  }
}

// ---------- mensajes tal como los deja la regla de IoT Core (03 D-05 L554) ----------
export function uuidv7(ms = Date.now()): string {
  const h = ms.toString(16).padStart(12, "0");
  const r = randomBytes(10);
  const hex = (b: Buffer) => b.toString("hex");
  const v = "7" + hex(r).slice(0, 3);
  const y = ((r[2] & 0x3f) | 0x80).toString(16).padStart(2, "0") + hex(r).slice(6, 8);
  return `${h.slice(0, 8)}-${h.slice(8, 12)}-${v}-${y}-${hex(r).slice(8, 20)}`;
}
export const iso = (ms: number) => new Date(ms).toISOString().replace(/\.\d{3}Z$/, "Z");
export const minuteFloor = (ms: number) => Math.floor(ms / 60000) * 60000;
export type Stat = { mean: number | null; min: number | null; max: number | null; n: number };
export const stat = (mean: number, n = 1): Stat => ({ mean, min: mean - 0.1, max: mean + 0.1, n });
export const NO_DATA: Stat = { mean: null, min: null, max: null, n: 0 };

export type Rule = { nodeId: string; receivedAtMs: number };
/** readings.v1 con los tres campos que agrega la regla; `variable` es el código del catálogo. */
export function readingsMsg(r: Rule, opts: { msgId?: string; sentAtMs?: number; reason?: string; minutes: [number, Stat][]; variable?: string; extra?: Record<string, unknown> }) {
  return {
    v: 1, msg_id: opts.msgId ?? uuidv7(r.receivedAtMs), sent_at: iso(opts.sentAtMs ?? r.receivedAtMs), config_version: 1,
    reason: opts.reason ?? "periodic",
    readings: opts.minutes.map(([ts, s]) => ({ ts: iso(ts), values: { [opts.variable ?? "temperature"]: s } })),
    ...opts.extra,
    node_id: r.nodeId, kind: "readings", received_at: r.receivedAtMs,
  };
}
export function eventMsg(r: Rule, msgId: string, code = "sensor_fault") {
  return { v: 1, msg_id: msgId, sent_at: iso(r.receivedAtMs), config_version: 1, reason: "on_change", code, ts: iso(r.receivedAtMs - 20000),
           detail: { sensor: "ltr390" }, node_id: r.nodeId, kind: "event", received_at: r.receivedAtMs };
}

// ---------- datos de apoyo persistentes (no se revierten: el núcleo corre en otra sesión) ----------
export type Site = { spaceId: string; nodeId: string };
export function seedSite(opts: { assigned?: boolean; variables?: string[] } = {}): Site {
  const spaceId = uuid(), nodeId = uuid();
  const vars = (opts.variables ?? ["temperature"]).map((c) =>
    `INSERT INTO space_variable (space_id,variable_id,enabled,thresholds,created_at) SELECT '${spaceId}', variable_id, true, '{}', now() FROM variable_catalog WHERE code='${c}';`).join("\n");
  const r = run(`
INSERT INTO space (space_id,name,slug,kind,capacity,timezone,opening_hours,color,boundary_version,occupancy_low,occupancy_high,occupancy_hysteresis,public_data_enabled,status,created_at,updated_at)
 VALUES ('${spaceId}','acc ${spaceId.slice(0, 8)}','${slug()}','court',10,'America/Lima','{}','#336699',0,0.40,0.80,0.05,false,'draft',now(),now());
${vars}
INSERT INTO node (node_id,thing_name,hardware_model,has_camera,is_emulated,status,agent_version,config_version,created_at,updated_at)
 VALUES ('${nodeId}','${nodeId}','acc-model',false,true,'active','0.0.0',1,now(),now());
${opts.assigned === false ? "" : `INSERT INTO node_assignment (node_assignment_id,node_id,space_id,valid,created_at) VALUES ('${uuid()}','${nodeId}','${spaceId}',tstzrange(now() - interval '30 days', NULL),now());`}
`);
  assert.equal(r.status, 0, `no se pudo preparar el sitio de prueba:\n${r.err.split("\n").slice(0, 6).join("\n")}`);
  return { spaceId, nodeId };
}
export const count = (sql: string): number => Number(scalar(sql));
export const minuteRows = (s: Site, variable = "temperature"): number =>
  count(`SELECT count(*) FROM reading_minute m JOIN variable_catalog v USING (variable_id) WHERE m.space_id='${s.spaceId}' AND v.code='${variable}'`);

// ---------- el núcleo en marcha ----------
export type Core = { stop(): void; log(): string; port: number };
function freePort(): Promise<number> {
  return new Promise((resolve, reject) => {
    const s = createServer();
    s.listen(0, "127.0.0.1", () => { const { port } = s.address() as { port: number }; s.close(() => resolve(port)); });
    s.on("error", reject);
  });
}
/** Arranca `./mvnw spring-boot:run` con la cola dada. Los nombres de variable son los de `spazia.ingest.*` (ver analisis.md, punto 1). */
export async function startCore(queueUrl: string, extra: Record<string, string> = {}): Promise<Core> {
  assert.ok(env.JAVA_HOME, "JAVA_HOME debe apuntar al JDK 21");
  const port = await freePort();
  const dbHost = env.SPAZIA_DB_HOST ?? "127.0.0.1", dbPort = env.SPAZIA_DB_PORT ?? "5432", dbName = env.SPAZIA_DB_NAME ?? "spazia";
  const coreEnv: NodeJS.ProcessEnv = {
    ...env,
    SPAZIA_DB_URL: `jdbc:postgresql://${dbHost}:${dbPort}/${dbName}`,
    SPAZIA_DB_APP_PASSWORD: env.SPAZIA_APP_PASSWORD ?? "", SPAZIA_DB_OWNER_PASSWORD: env.SPAZIA_OWNER_PASSWORD ?? "",
    SPAZIA_INGEST_QUEUE_URL: queueUrl, SPAZIA_INGEST_SQS_ENDPOINT: SQS,
    AWS_REGION: "us-east-1", AWS_ACCESS_KEY_ID: "local", AWS_SECRET_ACCESS_KEY: "local",
    ...extra,
  };
  const args = ["-B", "-ntp", "spring-boot:run", `-Dspring-boot.run.arguments=--server.port=${port}`];
  const cwd = join(ROOT, "backend");
  const child: ChildProcess = WIN ? spawn(`.${"\\"}mvnw.cmd`, args, { cwd, shell: true, env: coreEnv }) : spawn("./mvnw", args, { cwd, env: coreEnv, detached: true });
  let out = "";
  const keep = (b: Buffer) => { out = (out + b.toString()).slice(-200_000); };
  child.stdout?.on("data", keep); child.stderr?.on("data", keep);
  let exited = false;
  child.on("exit", () => { exited = true; });
  const stop = () => {
    if (!child.pid) return;
    if (WIN) spawnSync("taskkill", ["/pid", String(child.pid), "/T", "/F"]);
    else { try { process.kill(-child.pid); } catch { child.kill("SIGTERM"); } }
  };
  const end = Date.now() + 300_000;
  while (Date.now() < end) {
    if (exited) assert.fail(`el núcleo terminó al arrancar. Últimas líneas:\n${out.split("\n").slice(-12).join("\n")}`);
    try { if ((await fetch(`http://127.0.0.1:${port}/api/v1/health`)).status === 200) return { stop, log: () => out, port }; } catch { /* aún no escucha */ }
    await sleep(2000);
  }
  stop();
  assert.fail(`el núcleo no respondió 200 en 300 s. Últimas líneas:\n${out.split("\n").slice(-12).join("\n")}`);
}

/** Pausa (docker pause) o reanuda el contenedor de PostgreSQL de la Compose; exige SPAZIA_DB_CONTAINER. */
export function dbContainer(action: "pause" | "unpause"): void {
  assert.ok(env.SPAZIA_DB_CONTAINER, "SPAZIA_DB_CONTAINER debe nombrar el contenedor de la base para simular su caída");
  const r = spawnSync("docker", [action, env.SPAZIA_DB_CONTAINER], { encoding: "utf-8" });
  assert.equal(r.status, 0, `docker ${action} falló: ${r.stderr}`);
}
