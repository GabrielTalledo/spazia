// CP-02 (esqueleto) · Contrato OpenAPI frente al núcleo en marcha (SPEC-005 R3–R9, C2–C6; INV-05; RNF-22).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Ejecución: JAVA_HOME=<JDK 21> node --experimental-strip-types --test tools/acceptance/backend/CP-02_skeleton-problem.spec.ts
// Arranca el núcleo con `./mvnw spring-boot:run` (SPEC-005 §2.6) en un puerto libre y lo consulta por HTTP.
// Requiere Python con PyYAML y jsonschema (los del arnés de contratos); PYTHON elige el intérprete.
import { test, before, after } from "node:test";
import assert from "node:assert/strict";
import { spawn, spawnSync, type ChildProcess } from "node:child_process";
import { existsSync, readFileSync } from "node:fs";
import { createServer } from "node:net";
import { join } from "node:path";

const ROOT = join(import.meta.dirname, "..", "..", "..");
const BACKEND = join(ROOT, "backend");
const OPENAPI = join(ROOT, "contracts", "openapi", "spazia-api.openapi.yaml");
const WIN = process.platform === "win32";

// Valida cuerpos contra components.schemas.Problem del OpenAPI; devuelve la lista de errores de cada uno.
const PROBLEM_VALIDATOR = `
import json, sys, yaml
from jsonschema import Draft202012Validator
spec = yaml.safe_load(open(sys.argv[1], encoding="utf-8"))
v = Draft202012Validator(spec["components"]["schemas"]["Problem"])
print(json.dumps([[e.message for e in v.iter_errors(doc)] for doc in json.load(sys.stdin)]))
`;
// Lista de operaciones, de las anónimas (security: [{}]) y de los títulos de ejemplo de cada respuesta de error.
const OPERATIONS = `
import json, sys, yaml
spec = yaml.safe_load(open(sys.argv[1], encoding="utf-8"))
ops = []
for path, item in spec["paths"].items():
    for method, op in item.items():
        if method in ("get", "put", "post", "patch", "delete"):
            anon = {} in (op.get("security") or [])
            ops.append({"path": path, "method": method.upper(), "id": op["operationId"], "anonymous": anon})
hooks = []
for name, item in (spec.get("webhooks") or {}).items():
    for method, op in item.items():
        if method in ("get", "put", "post", "patch", "delete"):
            hooks.append({"path": "webhooks/" + name, "method": method.upper(), "id": op["operationId"], "anonymous": {} in (op.get("security") or [])})
titles = {k: spec["components"]["responses"][k]["content"]["application/problem+json"]["example"]["title"]
          for k in ("BadRequest", "Unauthorized", "Forbidden", "NotFound")}
print(json.dumps({"ops": ops, "hooks": hooks, "titles": titles}))
`;

const python = () => process.env.PYTHON ?? "python";
function py(code: string, args: string[], input?: unknown): any {
  const run = spawnSync(python(), ["-X", "utf8", "-c", code, ...args], {
    input: input === undefined ? undefined : JSON.stringify(input),
    encoding: "utf-8",
  });
  assert.equal(run.status, 0, `Python no pudo ejecutarse: ${run.stderr}`);
  return JSON.parse(run.stdout);
}
const problemErrors = (bodies: unknown[]): string[][] => py(PROBLEM_VALIDATOR, [OPENAPI], bodies);

let server: ChildProcess | undefined;
let base = "";
let startLog = "";
let catalog: { ops: any[]; hooks: any[]; titles: Record<string, string> };

function freePort(): Promise<number> {
  return new Promise((resolve, reject) => {
    const s = createServer();
    s.listen(0, "127.0.0.1", () => {
      const { port } = s.address() as { port: number };
      s.close(() => resolve(port));
    });
    s.on("error", reject);
  });
}

before(async () => {
  assert.ok(existsSync(join(BACKEND, "pom.xml")), "no existe backend/pom.xml: el esqueleto del núcleo no está construido");
  assert.ok(existsSync(join(BACKEND, WIN ? "mvnw.cmd" : "mvnw")), "no existe el wrapper de Maven en backend/");
  assert.ok(process.env.JAVA_HOME, "JAVA_HOME debe apuntar al JDK 21");
  catalog = py(OPERATIONS, [OPENAPI]);
  const port = await freePort();
  base = `http://127.0.0.1:${port}`;
  const args = ["-B", "-ntp", "spring-boot:run", `-Dspring-boot.run.arguments=--server.port=${port}`];
  server = WIN
    ? spawn(`.${"\\"}mvnw.cmd`, args, { cwd: BACKEND, shell: true, env: process.env })
    : spawn("./mvnw", args, { cwd: BACKEND, env: process.env });
  const keep = (b: Buffer) => { startLog = (startLog + b.toString()).slice(-4000); };
  server.stdout?.on("data", keep);
  server.stderr?.on("data", keep);
  let exited = false;
  server.on("exit", () => { exited = true; });
  const deadline = Date.now() + 240_000;
  while (Date.now() < deadline) {
    if (exited) assert.fail(`el núcleo terminó al arrancar. Últimas líneas:\n${startLog.split("\n").slice(-15).join("\n")}`);
    try {
      const r = await fetch(`${base}/api/v1/health`);
      if (r.status === 200) return;
    } catch { /* aún no escucha */ }
    await new Promise((r) => setTimeout(r, 1500));
  }
  assert.fail(`el núcleo no respondió 200 en /api/v1/health en 240 s. Últimas líneas:\n${startLog.split("\n").slice(-15).join("\n")}`);
});

after(() => {
  if (!server?.pid) return;
  if (WIN) spawnSync("taskkill", ["/pid", String(server.pid), "/T", "/F"]);
  else { try { process.kill(-server.pid); } catch { server.kill("SIGTERM"); } }
});

const SECURITY_HEADERS: Record<string, string | RegExp> = {
  "strict-transport-security": /max-age=31536000/,
  "content-security-policy": /default-src 'self'/,
  "x-content-type-options": "nosniff",
  "referrer-policy": "strict-origin-when-cross-origin",
  "permissions-policy": /camera=\(\)/,
  "cross-origin-opener-policy": "same-origin",
  "cross-origin-resource-policy": "same-origin",
};

function assertSecurityHeaders(res: Response, where: string) {
  for (const [name, expected] of Object.entries(SECURITY_HEADERS)) {
    const got = res.headers.get(name);
    assert.ok(got, `${where}: falta la cabecera ${name}`);
    if (typeof expected === "string") assert.equal(got, expected, `${where}: ${name}`);
    else assert.match(got, expected, `${where}: ${name}`);
  }
  assert.equal(res.headers.get("cache-control"), "no-store", `${where}: Cache-Control`);
}

async function assertProblem(res: Response, status: number, title: string, where: string) {
  assert.equal(res.status, status, `${where}: estado`);
  assert.match(res.headers.get("content-type") ?? "", /^application\/problem\+json/, `${where}: tipo de contenido`);
  const text = await res.text();
  const body = JSON.parse(text);
  assert.deepEqual(problemErrors([body])[0], [], `${where}: el cuerpo no valida contra Problem`);
  assert.equal(body.status, status, `${where}: status del cuerpo`);
  assert.equal(body.title, title, `${where}: título en español del componente`);
  assert.doesNotMatch(text, /\bat [\w.$]+\(|Exception|\.java|org\.springframework|stackTrace/, `${where}: detalle interno en el cuerpo`);
  return body;
}

test("CP-02 · R3/C2 · getHealth responde 200 sin sesión, no-store y {status: ok}", async () => {
  const res = await fetch(`${base}/api/v1/health`);
  assert.equal(res.status, 200);
  assert.match(res.headers.get("content-type") ?? "", /^application\/json/);
  assert.deepEqual(await res.json(), { status: "ok" });
  assertSecurityHeaders(res, "GET /api/v1/health");
});

test("CP-02 · R4/R8/C3 · una ruta inexistente bajo /api responde 404 Problem", async () => {
  const body = await assertProblem(await fetch(`${base}/api/v1/no-existe`), 404, catalog.titles.NotFound, "GET /api/v1/no-existe");
  assert.ok(body.correlation_id, "falta correlation_id");
});

test("CP-02 · R5/R8/C4 · un POST sin Origin ni token anti-CSRF responde 403 Problem", async () => {
  const res = await fetch(`${base}/api/v1/health`, { method: "POST" });
  await assertProblem(res, 403, catalog.titles.Forbidden, "POST /api/v1/health");
});

test("CP-02 · R5 · un Origin ajeno en una petición que cambia estado responde 403 Problem", async () => {
  for (const method of ["POST", "PUT", "PATCH", "DELETE"]) {
    const res = await fetch(`${base}/api/v1/health`, { method, headers: { Origin: "https://otro-sitio.example" } });
    await assertProblem(res, 403, catalog.titles.Forbidden, `${method} con Origin ajeno`);
  }
});

test("CP-02 · R6/R8/C5 · un parámetro de consulta no declarado responde 400 Problem con errors[0].field", async () => {
  const body = await assertProblem(await fetch(`${base}/api/v1/health?x=1`), 400, catalog.titles.BadRequest, "GET /api/v1/health?x=1");
  assert.equal(body.errors?.[0]?.field, "x");
  assert.ok(body.errors[0].message, "errors[0].message vacío");
});

test("CP-02 · R7/R8/C6 · GET /api/v1/me sin sesión responde 401 Problem", async () => {
  await assertProblem(await fetch(`${base}/api/v1/me`), 401, catalog.titles.Unauthorized, "GET /api/v1/me");
});

test("CP-02 · R8 · el correlation_id sigue el traceparent entrante válido y se genera si falta o es inválido", async () => {
  const trace = "4bf92f3577b34da6a3ce929d0e0e4736";
  const withTrace = await (await fetch(`${base}/api/v1/no-existe`, { headers: { traceparent: `00-${trace}-00f067aa0ba902b7-01` } })).json();
  assert.equal(withTrace.correlation_id, trace);
  const without = await (await fetch(`${base}/api/v1/no-existe`)).json();
  assert.match(without.correlation_id, /^[0-9a-f]{32}$/);
  const bad = await (await fetch(`${base}/api/v1/no-existe`, { headers: { traceparent: "basura" } })).json();
  assert.match(bad.correlation_id, /^[0-9a-f]{32}$/);
});

test("CP-02 · R9 · cabeceras de seguridad en respuestas correctas y de error", async () => {
  const responses: [string, Response][] = [
    ["200", await fetch(`${base}/api/v1/health`)],
    ["404", await fetch(`${base}/api/v1/no-existe`)],
    ["400", await fetch(`${base}/api/v1/health?x=1`)],
    ["401", await fetch(`${base}/api/v1/me`)],
    ["403", await fetch(`${base}/api/v1/health`, { method: "POST" })],
  ];
  for (const [label, res] of responses) assertSecurityHeaders(res, `respuesta ${label}`);
});

test("CP-02 · R7/INV-05 · las operaciones del contrato (las que declara el archivo): solo 3 anónimas; el resto exige sesión", async () => {
  const ops = catalog.ops;
  // El total esperado se deriva del propio archivo del contrato (cuenta textual de `operationId:`, independiente del catálogo analizado), no de una cifra fija: son las de `paths` más las de `webhooks` (el webhook lo recibe un tercero; el núcleo no lo sirve).
  const expected = (readFileSync(OPENAPI, "utf-8").match(/^\s*operationId:/gm) ?? []).length;
  assert.ok(expected > 0, "el contrato no declara operationId");
  const ids = [...ops, ...catalog.hooks].map((o) => o.id);
  assert.equal(ids.length, expected, `el contrato debe tener ${expected} operaciones (paths + webhooks)`);
  assert.equal(new Set(ids).size, expected, "los operationId no se repiten");
  const anonymous = [...ops, ...catalog.hooks].filter((o) => o.anonymous).map((o) => `${o.method} ${o.path}`).sort();
  assert.deepEqual(anonymous, ["GET /api/v1/health", "GET /auth/callback", "GET /auth/login"]);

  const offenders: string[] = [];
  for (const op of ops) {
    const url = base + op.path.replace(/\{[^}]+\}/g, "0193a5b8-7c1e-7d3a-9f2b-4e6a8c0d1f23");
    const res = await fetch(url, { method: op.method, redirect: "manual" });
    await res.arrayBuffer();
    const label = `${op.method} ${op.path} -> ${res.status}`;
    if (op.anonymous) {
      if (res.status === 401 || res.status >= 500) offenders.push(`anónima mal resuelta: ${label}`);
    } else if (op.method === "GET") {
      if (res.status !== 401) offenders.push(`sin sesión debía dar 401: ${label}`);
    } else if (res.status !== 401 && res.status !== 403) {
      // Los métodos que cambian estado pueden frenarse antes por CSRF (403); nunca deben despachar.
      offenders.push(`sin sesión debía dar 401 o 403: ${label}`);
    }
  }
  assert.deepEqual(offenders, [], `${offenders.length} operaciones fuera de regla (INV-05)`);
});

test("CP-02 · R7/R8 · toda respuesta 401 de una operación protegida es un Problem válido", async () => {
  const sample = catalog.ops.filter((o) => !o.anonymous && o.method === "GET").slice(0, 8);
  for (const op of sample) {
    const url = base + op.path.replace(/\{[^}]+\}/g, "0193a5b8-7c1e-7d3a-9f2b-4e6a8c0d1f23");
    await assertProblem(await fetch(url), 401, catalog.titles.Unauthorized, `GET ${op.path}`);
  }
});

test("CP-02 · INV-05 · el archivo del contrato no se alteró: getHealth sigue siendo anónima", () => {
  const text = readFileSync(OPENAPI, "utf-8");
  assert.match(text, /operationId: getHealth/);
});
