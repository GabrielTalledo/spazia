// SPEC-027 · Apoyo común de los escenarios protegidos de flota (LOTE-F5-04). Lo mantiene `qa`. No contiene requisitos.
// Caja negra: núcleo real + base de la Compose + emulador de SQS + un doble HTTP propio de IoT (Shadow, Publish, certificados,
// Jobs) y de Lambda (aprovisionador). Las llaves y certificados del doble son efímeros, se generan en memoria y no se guardan.
//
// Compuerta: ACCEPT_F5=FE-53,FE-54,FE-57 (o all). Sin ella, o sin entorno, cada prueba queda omitida con su motivo.
// Requiere Python con `cryptography` y `jsonschema` (los de edge/requirements-dev.txt); variable PYTHON opcional.
// El núcleo llega al doble de Lambda por AWS_ENDPOINT_URL_LAMBDA (variable de endpoint por servicio del SDK).
// Entorno (una sola corrida con contenedores a la vez en la máquina; candado C:/tmp/spazia-tc.lock):
//   docker compose --env-file infra/local/compose.env -f infra/local/compose.yaml down -v && ... up -d --wait
//   SPAZIA_DB_HOST=127.0.0.1 SPAZIA_DB_PORT=55432 SPAZIA_DB_CONTAINER=tesis-spazia-local-db-1 SPAZIA_APP_PASSWORD, SPAZIA_OWNER_PASSWORD
//   (los de compose.env) JAVA_HOME=$HOME/tools/jdk-21 JAVA_TOOL_OPTIONS=-Djdk.net.unixdomain.tmpdir=C:/tmp/jdkuds
//   ACCEPT_F5=all node --experimental-strip-types --test --test-concurrency=1 \
//     tools/acceptance/fleet/FE-53_baja-y-reasignacion.spec.ts tools/acceptance/fleet/FE-54_rotacion-de-certificado.spec.ts \
//     tools/acceptance/fleet/FE-57_actualizacion-por-etapas.spec.ts
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { randomBytes } from "node:crypto";
import { createServer, type IncomingMessage } from "node:http";
import {
  createQueues, startCore, run, scalar, seedSite, actor, api, send, waitFor, heartbeatMsg, presenceMsg, uuid, uuidv7, ALWAYS_OPEN,
  type Core, type Actor, type Site,
} from "../backend/SPEC-006_ingest-support.spec.ts";
import { f3Skip } from "../backend/SPEC-002_f3-support.spec.ts";

const ENV = await f3Skip();
const GATE = (process.env.ACCEPT_F5 ?? "").split(",").map((s) => s.trim());
export const skipOf = (id: string): string | false =>
  !GATE.includes("all") && !GATE.includes(id) ? `compuerta cerrada: ACCEPT_F5 no incluye ${id}` : ENV;
export const enabled = (id: string): boolean => skipOf(id) === false;

export const FLEET_ENV = "test";
const TERMINAL = new Set(["SUCCEEDED", "FAILED", "REJECTED", "TIMED_OUT", "CANCELED", "REMOVED"]);

// ---------- claves y certificados efímeros ----------
const CRYPTO = `
import datetime, hashlib, json, sys
from cryptography import x509
from cryptography.hazmat.primitives import hashes, serialization
from cryptography.hazmat.primitives.asymmetric import ec
from cryptography.x509.oid import NameOID
name = lambda cn: x509.Name([x509.NameAttribute(NameOID.COMMON_NAME, cn)])
pem = lambda o: o.public_bytes(serialization.Encoding.PEM).decode()
arg = json.load(sys.stdin)
if arg["mode"] == "csr":
    key = ec.generate_private_key(ec.SECP256R1())
    csr = x509.CertificateSigningRequestBuilder().subject_name(name(arg["cn"])).sign(key, hashes.SHA256())
    print(json.dumps({"csr": pem(csr)}))
else:
    csr = x509.load_pem_x509_csr(arg["csr"].encode())
    ca = ec.generate_private_key(ec.SECP256R1())
    now = datetime.datetime.now(datetime.timezone.utc).replace(microsecond=0)
    end = now + datetime.timedelta(days=365)
    cert = (x509.CertificateBuilder().subject_name(csr.subject).issuer_name(name("acc-ca")).public_key(csr.public_key())
            .serial_number(x509.random_serial_number()).not_valid_before(now).not_valid_after(end).sign(ca, hashes.SHA256()))
    der = cert.public_bytes(serialization.Encoding.DER)
    print(json.dumps({"pem": pem(cert), "id": hashlib.sha256(der).hexdigest(), "nb": int(now.timestamp()), "na": int(end.timestamp())}))
`;
function crypto(arg: Record<string, string>): any {
  const r = spawnSync(process.env.PYTHON ?? "python", ["-X", "utf8", "-c", CRYPTO], { input: JSON.stringify(arg), encoding: "utf-8" });
  assert.equal(r.status, 0, `generación de claves: ${r.stderr?.split("\n").slice(-4).join(" ")}`);
  return JSON.parse(r.stdout);
}
/** Solicitud de firma EC P-256 con el CN indicado; la clave privada no sale del proceso que la genera. */
export const makeCsr = (cn: string): string => crypto({ mode: "csr", cn }).csr;

// ---------- doble de IoT y Lambda ----------
export type FleetCall = { op: string; thing?: string; certId?: string; status?: string; jobId?: string; topic?: string; payload?: any; raw: string; at: number };
export type Job = { jobId: string; targets: string[]; document: any; canceled: boolean; executions: Map<string, { status: string; details: Record<string, string> }> };
export type FakeFleet = {
  url: string; calls: FleetCall[]; jobs: Map<string, Job>; issued: { certificateId: string; nodeId?: string }[];
  certIdOf(thing: string): string;
  jobsFor(thing: string): Job[];
  setExecution(jobId: string, thing: string, status: string, details?: Record<string, string>): void;
  openJobsFor(thing: string): Job[];
  revoked(certId: string): boolean;
  stop(): void;
};

export async function startFakeFleet(): Promise<FakeFleet> {
  const calls: FleetCall[] = [];
  const jobs = new Map<string, Job>();
  const issued: FakeFleet["issued"] = [];
  const certs = new Map<string, string>();
  const validity = new Map<string, { nb: number; na: number }>();
  const status = new Map<string, string>();
  const shadows = new Map<string, any>();
  const certIdOf = (thing: string) => { if (!certs.has(thing)) certs.set(thing, randomBytes(32).toString("hex")); return certs.get(thing)!; };
  const extra = new Map<string, Set<string>>();
  const arnThing = (arn: string) => arn.split("/").pop()!;
  const read = (req: IncomingMessage) => new Promise<string>((r) => { const c: Buffer[] = []; req.on("data", (b) => c.push(b)); req.on("end", () => r(Buffer.concat(c).toString("utf8"))); });
  const parse = (s: string): any => { try { return JSON.parse(s); } catch { return s; } };

  const server = createServer(async (req, res) => {
    const u = new URL(req.url ?? "/", "http://x");
    const raw = await read(req);
    const body = parse(raw);
    const method = req.method ?? "GET";
    const path = u.pathname;
    const record = (op: string, more: Partial<FleetCall> = {}) => calls.push({ op, raw, payload: body, at: Date.now(), ...more });
    const json = (code: number, out: unknown, type?: string) => {
      res.writeHead(code, { "content-type": "application/json", ...(type ? { "x-amzn-errortype": type } : {}) });
      res.end(out === undefined ? "" : JSON.stringify(out));
    };
    const missing = () => json(404, { message: "not found" }, "ResourceNotFoundException");
    let m: RegExpMatchArray | null;
    try {
      if ((m = path.match(/^\/things\/([^/]+)\/shadow$/))) {
        const thing = decodeURIComponent(m[1]), key = `${thing}|${u.searchParams.get("name") ?? ""}`;
        if (method === "GET") { record("GetThingShadow", { thing }); return shadows.has(key) ? json(200, shadows.get(key)) : missing(); }
        record("UpdateThingShadow", { thing });
        const prev = shadows.get(key) ?? { state: {}, version: 0 };
        shadows.set(key, { state: { ...prev.state, ...(body?.state ?? {}) }, version: prev.version + 1, metadata: {} });
        return json(200, shadows.get(key));
      }
      if ((m = path.match(/^\/topics\/(.+)$/))) { record("Publish", { topic: decodeURIComponent(m[1]) }); return json(200, undefined); }
      if ((m = path.match(/^\/things\/([^/]+)\/principals$/))) {
        const thing = decodeURIComponent(m[1]);
        record(method === "GET" ? "ListThingPrincipals" : `${method} principals`, { thing });
        const ids = [certIdOf(thing), ...(extra.get(thing) ?? [])];
        return json(200, { principals: ids.map((i) => `arn:aws:iot:us-east-1:000000000000:cert/${i}`) });
      }
      if ((m = path.match(/^\/certificates\/([^/]+)$/))) {
        const id = decodeURIComponent(m[1]);
        if (method === "PUT") {
          const s = u.searchParams.get("newStatus") ?? "";
          record("UpdateCertificate", { certId: id, status: s });
          status.set(id, s);
          return json(200, undefined);
        }
        record("DescribeCertificate", { certId: id });
        const v = validity.get(id) ?? { nb: Math.floor(Date.now() / 1000) - 86400 * 300, na: Math.floor(Date.now() / 1000) + 86400 * 60 };
        return json(200, { certificateDescription: { certificateId: id, certificateArn: `arn:aws:iot:us-east-1:000000000000:cert/${id}`, status: status.get(id) ?? "ACTIVE", validity: { notBefore: v.nb, notAfter: v.na } } });
      }
      if (path.match(/^\/2015-03-31\/functions\/[^/]+\/invocations$/)) {
        const action = String(body?.action ?? "");
        record(`Lambda:${action}`);
        if (action === "attach_policy") return json(200, { attached: true });
        if (action.includes("detach")) return json(200, { detached: true });
        const csr = Object.values(body ?? {}).find((v): v is string => typeof v === "string" && v.includes("BEGIN CERTIFICATE REQUEST"));
        if (!csr) return json(200, { attached: true, detached: true });
        const cert = crypto({ mode: "sign", csr });
        validity.set(cert.id, { nb: cert.nb, na: cert.na });
        const nodeId = typeof body.nodeId === "string" ? body.nodeId : undefined;
        issued.push({ certificateId: cert.id, nodeId });
        if (nodeId) extra.set(nodeId, new Set([...(extra.get(nodeId) ?? []), cert.id]));
        return json(200, { certificateId: cert.id, certificatePem: cert.pem, notBefore: new Date(cert.nb * 1000).toISOString(), notAfter: new Date(cert.na * 1000).toISOString(), attached: true });
      }
      if ((m = path.match(/^\/things\/([^/]+)\/jobs\/([^/]+)(\/cancel)?$/))) {
        const thing = decodeURIComponent(m[1]), jobId = decodeURIComponent(m[2]);
        const execution = jobs.get(jobId)?.executions.get(thing);
        record(m[3] ? "CancelJobExecution" : "DescribeJobExecution", { thing, jobId });
        if (!execution) return missing();
        if (m[3]) { execution.status = "CANCELED"; return json(200, undefined); }
        return json(200, { execution: { jobId, status: execution.status, thingArn: `arn:aws:iot:us-east-1:000000000000:thing/${thing}`, statusDetails: { detailsMap: execution.details } } });
      }
      if ((m = path.match(/^\/things\/([^/]+)\/jobs$/))) {
        const thing = decodeURIComponent(m[1]);
        record("ListJobExecutionsForThing", { thing });
        return json(200, { executionSummaries: [...jobs.values()].filter((j) => j.executions.has(thing)).map((j) => ({ jobId: j.jobId, jobExecutionSummary: { status: j.executions.get(thing)!.status } })) });
      }
      if ((m = path.match(/^\/jobs\/([^/]+)(\/cancel|\/things)?$/))) {
        const jobId = decodeURIComponent(m[1]);
        const job = jobs.get(jobId);
        if (method === "PUT" && !m[2]) {
          const targets = (body?.targets ?? []).map(arnThing);
          jobs.set(jobId, { jobId, targets, document: parse(String(body?.document ?? "")), canceled: false, executions: new Map(targets.map((t: string) => [t, { status: "QUEUED", details: {} }])) });
          record("CreateJob", { jobId });
          return json(200, { jobId, jobArn: `arn:aws:iot:us-east-1:000000000000:job/${jobId}` });
        }
        record(m[2] === "/cancel" ? "CancelJob" : m[2] === "/things" ? "ListJobExecutionsForJob" : method === "DELETE" ? "DeleteJob" : "DescribeJob", { jobId });
        if (!job) return missing();
        if (m[2] === "/cancel" || method === "DELETE") {
          job.canceled = true;
          for (const e of job.executions.values()) if (!TERMINAL.has(e.status)) e.status = "CANCELED";
          return json(200, { jobId });
        }
        if (m[2] === "/things") return json(200, { executionSummaries: [...job.executions].map(([t, e]) => ({ thingArn: `arn:aws:iot:us-east-1:000000000000:thing/${t}`, jobExecutionSummary: { status: e.status } })) });
        const done = [...job.executions.values()].every((e) => TERMINAL.has(e.status));
        return json(200, { job: { jobId, status: job.canceled ? "CANCELED" : done ? "COMPLETED" : "IN_PROGRESS" } });
      }
      record(`${method} ${path}`);
      return method === "GET" ? missing() : json(200, {});
    } catch (e) {
      record(`error ${method} ${path}`);
      return json(500, { message: String(e) }, "InternalFailureException");
    }
  });
  await new Promise<void>((r) => server.listen(0, "127.0.0.1", () => r()));
  const { port } = server.address() as { port: number };
  const jobsFor = (thing: string) => [...jobs.values()].filter((j) => j.targets.includes(thing));
  return {
    url: `http://127.0.0.1:${port}`, calls, jobs, issued, certIdOf, jobsFor,
    setExecution: (jobId, thing, s, details = {}) => { jobs.get(jobId)!.executions.set(thing, { status: s, details }); },
    openJobsFor: (thing) => jobsFor(thing).filter((j) => !j.canceled && !TERMINAL.has(j.executions.get(thing)!.status)),
    revoked: (certId) => calls.some((c) => c.op === "UpdateCertificate" && c.certId === certId && c.status === "REVOKED"),
    stop: () => server.close(),
  };
}

// ---------- núcleo y datos ----------
export type Rig = { fleet: FakeFleet; core: Core; queueUrl: string; stop(): void };
export async function boot(): Promise<Rig> {
  const fleet = await startFakeFleet();
  const q = await createQueues();
  const core = await startCore(q.url, {
    SPAZIA_ASSISTANT_PROVIDER: "none", SPAZIA_SCHEDULING_POLL_INTERVAL_MS: "2000",
    SPAZIA_IOT_DATA_ENDPOINT: fleet.url, SPAZIA_IOT_CONTROL_ENDPOINT: fleet.url, SPAZIA_IOT_ENVIRONMENT: FLEET_ENV,
    AWS_ENDPOINT_URL_LAMBDA: fleet.url, SPAZIA_AWS_ACCOUNT_ID: "000000000000",
    SPAZIA_JOBS_PRESIGN_ROLE_ARN: "arn:aws:iam::000000000000:role/tesis-spazia-test-jobs",
    SPAZIA_DEVICES_MODELS_JOBS_POLL_INTERVAL_MS: "2000", SPAZIA_DEVICES_MODELS_JOBS_EVENT_CHECK_INTERVAL_MS: "2000",
  });
  return { fleet, core, queueUrl: q.url, stop: () => { core.stop(); fleet.stop(); } };
}
export function sql(statement: string): void {
  const r = run(statement);
  assert.equal(r.status, 0, `SQL de preparación: ${r.err.split("\n").slice(0, 4).join(" ")}`);
}
export const num = (q: string): number => Number(scalar(q));
export const brief = (r: { status: number; body: unknown }) => `${r.status} ${JSON.stringify(r.body).slice(0, 240)}`;
export const adminMfa = (): Actor => actor("admin", [], { mfa: true });

/** Nodo activo, asignado y con su certificado activo registrado (vigencia lejos de los umbrales de aviso). */
export function fleetNode(rig: Rig): Site & { certId: string } {
  const site = seedSite({ status: "active", openingHours: ALWAYS_OPEN, variables: ["temperature"] });
  const certId = rig.fleet.certIdOf(site.nodeId);
  sql(`INSERT INTO node_certificate (certificate_id,node_id,status,not_before,not_after,activated_at)
       VALUES ('${certId}','${site.nodeId}','active',now() - interval '300 days',now() + interval '60 days',now() - interval '300 days');`);
  return { ...site, certId };
}
export async function online(rig: Rig, nodeId: string): Promise<void> {
  const r = { nodeId, receivedAtMs: Date.now() };
  await send(rig.queueUrl, [presenceMsg(r, "connected"), heartbeatMsg(r)]);
}
/** Pide la rotación reintentando mientras el núcleo aún no vea al nodo en línea. */
export async function rotate(rig: Rig, admin: Actor, nodeId: string): Promise<{ rotationId: string }> {
  await online(rig, nodeId);
  const r = await waitFor("la rotación aceptada", () => api(rig.core, "POST", `/api/v1/nodes/${nodeId}/certificate/rotate`, admin),
    (x) => !(x.status === 409 && x.body?.code === "node_offline"), 60_000, 3000);
  assert.equal(r.status, 202, brief(r));
  return { rotationId: r.body.rotation_id };
}
export function csrMsg(nodeId: string, rotationId: string, csrPem: string, msgId = uuidv7()) {
  const now = Date.now();
  return { v: 1, msg_id: msgId, sent_at: new Date(now).toISOString(), config_version: 1, reason: "on_demand", rotation_id: rotationId,
    csr_pem: csrPem, node_id: nodeId, kind: "csr", received_at: now };
}
export const certState = (certId: string): string => scalar(`SELECT status || ':' || coalesce(revoke_reason,'') FROM node_certificate WHERE certificate_id='${certId}'`);
export function assertNoPrivateKey(rig: Rig, ...responses: unknown[]): void {
  const mark = /PRIVATE KEY/;
  assert.ok(!rig.fleet.calls.some((c) => mark.test(c.raw)), "ningún mensaje hacia IoT o Lambda lleva clave privada");
  assert.ok(!mark.test(rig.core.log()), "el registro del núcleo no lleva clave privada");
  assert.ok(!mark.test(JSON.stringify(responses)), "ninguna respuesta lleva clave privada");
}
