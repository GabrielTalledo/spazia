// Soporte de los escenarios protegidos de la ingesta (LOTE-F1-04). No es un escenario: lo importan los *.spec.ts.
// Entorno requerido (Compose local con base nueva y emulador de SQS compatible; el núcleo migra con Flyway al arrancar):
//   SPAZIA_DB_* (administrador, ver SPEC-001_schema-support.spec.ts), SPAZIA_APP_PASSWORD y SPAZIA_OWNER_PASSWORD (roles de la aplicación),
//   SPAZIA_SQS_ENDPOINT (por defecto http://127.0.0.1:9324), JAVA_HOME (JDK 21), SPAZIA_DB_CONTAINER (solo para pausar la base).
// Ejecutar con --test-concurrency=1: los escenarios comparten la base y el tope de cortes por hora de la flota.
import { spawn, spawnSync, type ChildProcess } from "node:child_process";
import { randomBytes, createHash } from "node:crypto";
import { createServer } from "node:net";
import { createServer as createHttpServer, type IncomingMessage } from "node:http";
import { join } from "node:path";
import assert from "node:assert/strict";
import { run, scalar as schemaScalar, uuid, slug } from "./SPEC-001_schema-support.spec.ts";

export { run, uuid };
/** `scalar` del soporte del esquema envuelve el SQL en BEGIN … ROLLBACK; aquí se cierra la consulta con «;» si falta. */
export const scalar = (sql: string): string => schemaScalar(/;\s*$/.test(sql) ? sql : `${sql};`);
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
export function seedSite(opts: { assigned?: boolean; variables?: string[]; status?: "draft" | "active" | "archived"; openingHours?: Record<string, string[][]> } = {}): Site {
  const spaceId = uuid(), nodeId = uuid();
  const vars = (opts.variables ?? ["temperature"]).map((c) =>
    `INSERT INTO space_variable (space_id,variable_id,enabled,thresholds,created_at) SELECT '${spaceId}', variable_id, true, '{}', now() FROM variable_catalog WHERE code='${c}';`).join("\n");
  const r = run(`
INSERT INTO space (space_id,name,slug,kind,capacity,timezone,opening_hours,color,boundary_version,occupancy_low,occupancy_high,occupancy_hysteresis,public_data_enabled,status,created_at,updated_at)
 VALUES ('${spaceId}','acc ${spaceId.slice(0, 8)}','${slug()}','court',10,'America/Lima','${JSON.stringify(opts.openingHours ?? {})}','#336699',0,0.40,0.80,0.05,false,'${opts.status ?? "draft"}',now(),now());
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

// =====================================================================================================================
// Lectura, flujo en vivo y dispositivos (LOTE-F1-05 y LOTE-F1-06). Interfaz que los escenarios esperan del núcleo
// (ver .dev/lotes/LOTE-F1-05/analisis.md y LOTE-F1-06/analisis.md):
//   · sesión: cookie __Host-session cuyo SHA-256 (bytes UTF-8 del valor) es user_session.token_hash (SPEC-003 R8);
//     rol en app_user.role, alcance en space_assignment; mfa_verified = TOTP vigente en la sesión (SPEC-003 R11).
//   · escrituras: cabeceras Origin = SPAZIA_ALLOWED_ORIGIN y X-CSRF-Token no vacío (filtro anti-CSRF vigente).
//   · IoT: SPAZIA_IOT_DATA_ENDPOINT (plano de datos: Shadow y Publish) y SPAZIA_IOT_CONTROL_ENDPOINT (UpdateCertificate,
//     ListThingPrincipals) sustituyen los endpoints del SDK; SPAZIA_IOT_ENVIRONMENT es el segmento <entorno> del tópico.
// =====================================================================================================================
export const ORIGIN = env.SPAZIA_ALLOWED_ORIGIN ?? "http://localhost:5173";
/** Horario semanal que cubre todo el día (data-model §3.1; formato de claves propuesto en el análisis de LOTE-F1-05). */
export const ALWAYS_OPEN: Record<string, string[][]> = Object.fromEntries(
  ["mon", "tue", "wed", "thu", "fri", "sat", "sun"].map((d) => [d, [["00:00", "24:00"]]]));

export type Actor = { userId: string; cookie: string };
/** Crea un usuario con su rol, sus espacios y una sesión válida; devuelve la cookie. */
export function actor(role: "user" | "operator" | "admin", spaceIds: string[] = [], opts: { mfa?: boolean } = {}): Actor {
  const userId = uuid();
  const token = randomBytes(32).toString("base64url");
  const hash = createHash("sha256").update(token, "utf8").digest("hex");
  const assigns = spaceIds.map((s) => `INSERT INTO space_assignment (app_user_id,space_id,created_at) VALUES ('${userId}','${s}',now());`).join("\n");
  const r = run(`
INSERT INTO app_user (app_user_id,issuer,subject,email,display_name,avatar_color,role,status,created_at,updated_at)
 VALUES ('${userId}','acc','${userId}','acc-${userId.slice(0, 8)}@example.invalid','Persona de prueba','#336699','${role}','active',now(),now());
${assigns}
INSERT INTO user_session (token_hash,app_user_id,created_at,last_seen_at,idle_expires_at,absolute_expires_at,mfa_verified,ip_trunc,user_agent)
 VALUES (decode('${hash}','hex'),'${userId}',now(),now(),now() + interval '8 hours',now() + interval '12 hours',${opts.mfa ? "true" : "false"},'127.0.0.0','acc');
`);
  assert.equal(r.status, 0, `no se pudo preparar el actor:\n${r.err.split("\n").slice(0, 6).join("\n")}`);
  return { userId, cookie: `__Host-session=${token}` };
}

export type ApiResponse = { status: number; headers: Headers; body: any };
export async function api(core: Core, method: string, path: string, who: Actor | null, body?: unknown, headers: Record<string, string> = {}): Promise<ApiResponse> {
  const h: Record<string, string> = { accept: "application/json", ...headers };
  if (who) h.cookie = who.cookie;
  if (method !== "GET") { h.origin = ORIGIN; h["x-csrf-token"] = "acc"; }
  if (body !== undefined) h["content-type"] = "application/json";
  const res = await fetch(`http://127.0.0.1:${core.port}${path}`, { method, headers: h, body: body === undefined ? undefined : typeof body === "string" ? body : JSON.stringify(body) });
  const text = await res.text();
  let parsed: any = text;
  try { parsed = text ? JSON.parse(text) : null; } catch { /* no es JSON */ }
  return { status: res.status, headers: res.headers, body: parsed };
}

export type SseEvent = { event: string; id?: string; data: any; at: number };
export type Stream = { status: number; headers: Headers; events: SseEvent[]; retry: number[]; close(): void };
/** Abre /api/v1/stream y acumula los eventos en segundo plano. */
export async function openStream(core: Core, who: Actor, opts: { spaceId?: string; lastEventId?: string } = {}): Promise<Stream> {
  const ctl = new AbortController();
  const h: Record<string, string> = { accept: "text/event-stream", cookie: who.cookie };
  if (opts.lastEventId) h["last-event-id"] = opts.lastEventId;
  const q = opts.spaceId ? `?space_id=${opts.spaceId}` : "";
  const res = await fetch(`http://127.0.0.1:${core.port}/api/v1/stream${q}`, { headers: h, signal: ctl.signal });
  const s: Stream = { status: res.status, headers: res.headers, events: [], retry: [], close: () => ctl.abort() };
  if (res.status !== 200 || !res.body) { await res.text().catch(() => ""); return s; }
  const reader = res.body.getReader();
  const dec = new TextDecoder();
  void (async () => {
    let buf = "";
    try {
      for (;;) {
        const { value, done } = await reader.read();
        if (done) break;
        buf += dec.decode(value, { stream: true }).replace(/\r\n?/g, "\n");
        let i: number;
        while ((i = buf.indexOf("\n\n")) >= 0) {
          const block = buf.slice(0, i); buf = buf.slice(i + 2);
          let event = "message", id: string | undefined; const data: string[] = [];
          for (const line of block.split("\n")) {
            if (line.startsWith(":")) continue;
            const c = line.indexOf(":");
            const k = c >= 0 ? line.slice(0, c) : line;
            const v = c >= 0 ? line.slice(c + 1).replace(/^ /, "") : "";
            if (k === "event") event = v; else if (k === "id") id = v; else if (k === "data") data.push(v);
            else if (k === "retry") s.retry.push(Number(v));
          }
          if (data.length === 0 && event === "message") continue;
          let d: any = data.join("\n");
          try { d = JSON.parse(d); } catch { /* texto */ }
          s.events.push({ event, id, data: d, at: Date.now() });
        }
      }
    } catch { /* flujo cerrado */ }
  })();
  return s;
}
export const statesFor = (s: Stream, spaceId: string, sinceMs = 0) =>
  s.events.filter((e) => e.event === "state" && e.data?.space_id === spaceId && e.at >= sinceMs);

// ---------- mensajes del nodo (heartbeat, ack, presence) tal como los deja la regla ----------
export function heartbeatMsg(r: Rule, opts: { msgId?: string; tsMs?: number } = {}) {
  return { v: 1, msg_id: opts.msgId ?? uuidv7(r.receivedAtMs), sent_at: iso(r.receivedAtMs), config_version: 1, reason: "periodic",
    ts: iso(opts.tsMs ?? r.receivedAtMs), uptime_s: 3600, cpu_pct: 20, mem_pct: 40, disk_pct: 30, soc_temp_c: 50, throttled: false,
    queue_depth: 0, link_type: "ethernet", rssi_dbm: null, agent_version: "1.0.0", model_version: null, inference_p95_ms: null,
    valid_capture_ratio: null, node_id: r.nodeId, kind: "heartbeat", received_at: r.receivedAtMs };
}
export function ackMsg(r: Rule, commandId: string, state: string, opts: { msgId?: string; attempt?: number; code?: string | null } = {}) {
  return { v: 1, msg_id: opts.msgId ?? uuidv7(r.receivedAtMs), sent_at: iso(r.receivedAtMs), config_version: 1, reason: "on_demand",
    command_id: commandId, attempt: opts.attempt ?? 1, state, code: opts.code ?? null, detail: null,
    node_id: r.nodeId, kind: "ack", received_at: r.receivedAtMs };
}
export function presenceMsg(r: Rule, event: "connected" | "disconnected") {
  return { node_id: r.nodeId, kind: "presence", presence_event: event, received_at: r.receivedAtMs, timestamp: r.receivedAtMs - 100,
    client_id: r.nodeId, session_identifier: uuid() };
}

// ---------- AWS IoT simulado (plano de datos y de control, sin firma) ----------
export type IotCall = { op: string; thing?: string; shadow?: string | null; topic?: string; payload?: any; bytes?: number; certId?: string; status?: string; at: number };
export type FakeIot = {
  url: string; calls: IotCall[]; certIdOf(thing: string): string;
  shadow(thing: string): any; setReported(thing: string, reported: unknown): void; setDesired(thing: string, desired: unknown): void; stop(): void;
};
function deepMerge(a: any, b: any): any {
  if (b === null) return undefined;
  if (typeof b !== "object" || Array.isArray(b) || typeof a !== "object" || a === null || Array.isArray(a)) return b;
  const out: any = { ...a };
  for (const [k, v] of Object.entries(b)) { const m = deepMerge(a[k], v); if (m === undefined) delete out[k]; else out[k] = m; }
  return out;
}
function shadowDelta(desired: any, reported: any): any {
  if (typeof desired !== "object" || desired === null || Array.isArray(desired)) return JSON.stringify(desired) === JSON.stringify(reported) ? undefined : desired;
  const out: any = {};
  for (const [k, v] of Object.entries(desired)) { const d = shadowDelta(v, reported?.[k]); if (d !== undefined) out[k] = d; }
  return Object.keys(out).length ? out : undefined;
}
/** Servidor HTTP que responde como IoT Data Plane (Shadow con nombre, Publish) e IoT (UpdateCertificate, ListThingPrincipals). */
export async function startFakeIot(): Promise<FakeIot> {
  const calls: IotCall[] = [];
  const shadows = new Map<string, { state: any; version: number }>();       // clave `${thing}|${nombre}`
  const certs = new Map<string, string>();
  const certIdOf = (thing: string) => { if (!certs.has(thing)) certs.set(thing, randomBytes(32).toString("hex")); return certs.get(thing)!; };
  const doc = (key: string) => {
    const s = shadows.get(key)!;
    const d = shadowDelta(s.state.desired, s.state.reported);
    return { state: { ...s.state, ...(d ? { delta: d } : {}) }, metadata: {}, version: s.version, timestamp: Math.floor(Date.now() / 1000) };
  };
  const update = (key: string, state: unknown) => {
    const s = shadows.get(key) ?? { state: {}, version: 0 };
    s.state = deepMerge(s.state, state) ?? {}; s.version += 1; shadows.set(key, s);
  };
  const read = (req: IncomingMessage) => new Promise<Buffer>((r) => { const c: Buffer[] = []; req.on("data", (b) => c.push(b)); req.on("end", () => r(Buffer.concat(c))); });
  const server = createHttpServer(async (req, res) => {
    const u = new URL(req.url ?? "/", "http://x");
    const raw = await read(req);
    const json = (code: number, body: unknown, type?: string) => {
      res.writeHead(code, { "content-type": "application/json", ...(type ? { "x-amzn-errortype": type } : {}) });
      res.end(body === undefined ? "" : JSON.stringify(body));
    };
    const path = u.pathname;
    let m: RegExpMatchArray | null;
    if ((m = path.match(/^\/things\/([^/]+)\/shadow$/))) {
      const thing = decodeURIComponent(m[1]), name = u.searchParams.get("name");
      const key = `${thing}|${name ?? ""}`;
      if (req.method === "GET") {
        calls.push({ op: "GetThingShadow", thing, shadow: name, at: Date.now() });
        return shadows.has(key) ? json(200, doc(key)) : json(404, { message: "No shadow exists" }, "ResourceNotFoundException");
      }
      if (req.method === "POST") {
        let payload: any;
        try { payload = JSON.parse(raw.toString("utf8")); } catch { return json(400, { message: "bad json" }, "InvalidRequestException"); }
        calls.push({ op: "UpdateThingShadow", thing, shadow: name, payload, bytes: raw.length, at: Date.now() });
        if (raw.length > 8192) return json(413, { message: "too large" }, "RequestEntityTooLargeException");
        update(key, payload.state ?? {});
        return json(200, doc(key));
      }
    }
    if ((m = path.match(/^\/topics\/(.+)$/)) && req.method === "POST") {
      let payload: any = raw.toString("utf8");
      try { payload = JSON.parse(payload); } catch { /* texto */ }
      calls.push({ op: "Publish", topic: decodeURIComponent(m[1]), payload, bytes: raw.length, at: Date.now() });
      return json(200, undefined);
    }
    if ((m = path.match(/^\/things\/([^/]+)\/principals$/)) && req.method === "GET") {
      const thing = decodeURIComponent(m[1]);
      calls.push({ op: "ListThingPrincipals", thing, at: Date.now() });
      return json(200, { principals: [`arn:aws:iot:us-east-1:000000000000:cert/${certIdOf(thing)}`], nextToken: null });
    }
    if ((m = path.match(/^\/certificates\/([^/]+)$/)) && req.method === "PUT") {
      calls.push({ op: "UpdateCertificate", certId: decodeURIComponent(m[1]), status: u.searchParams.get("newStatus") ?? "", at: Date.now() });
      return json(200, undefined);
    }
    calls.push({ op: `unknown ${req.method} ${path}`, at: Date.now() });
    return json(404, { message: "unknown operation" }, "ResourceNotFoundException");
  });
  await new Promise<void>((r) => server.listen(0, "127.0.0.1", () => r()));
  const { port } = server.address() as { port: number };
  return {
    url: `http://127.0.0.1:${port}`, calls, certIdOf,
    shadow: (thing) => (shadows.has(`${thing}|config`) ? doc(`${thing}|config`) : null),
    setReported: (thing, reported) => update(`${thing}|config`, { reported }),
    setDesired: (thing, desired) => update(`${thing}|config`, { desired }),
    stop: () => server.close(),
  };
}
export const IOT_ENV = "test";
export const iotEnv = (iot: FakeIot): Record<string, string> => ({
  SPAZIA_IOT_DATA_ENDPOINT: iot.url, SPAZIA_IOT_CONTROL_ENDPOINT: iot.url, SPAZIA_IOT_ENVIRONMENT: IOT_ENV,
});
export const commandTopic = (nodeId: string) => `tesis-spazia/${IOT_ENV}/v1/${nodeId}/commands`;
/** Publicaciones de una orden en su tópico (cualquier intento). */
export const publishesOf = (iot: FakeIot, nodeId: string, commandId: string) =>
  iot.calls.filter((c) => c.op === "Publish" && c.topic === commandTopic(nodeId) && c.payload?.command_id === commandId);
