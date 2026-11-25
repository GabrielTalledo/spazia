// CP-01 · Rutas de DLT-035 y DLT-036 y reglas de DLT-037 en la OpenAPI (SPEC-006 R1 a R5; INV-05).
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Ejecución: node --experimental-strip-types --test tools/acceptance/contracts/CP-01_openapi-dlt035-036.spec.ts
// Requiere Python con PyYAML; PYTHON elige el intérprete. La base de compatibilidad es el ancestro común con la rama base (BASE_REF la fija).
import { test } from "node:test";
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { readFileSync } from "node:fs";
import { join } from "node:path";

const ROOT = join(import.meta.dirname, "..", "..", "..");
const FILE = "contracts/openapi/spazia-api.openapi.yaml";

const LOADER = `
import json, sys, yaml
print(json.dumps(yaml.safe_load(sys.stdin.read())))
`;

function parse(text: string): any {
  const run = spawnSync(process.env.PYTHON ?? "python", ["-X", "utf8", "-c", LOADER], {
    input: text,
    encoding: "utf-8",
    maxBuffer: 64 << 20,
  });
  assert.equal(run.status, 0, `no se pudo leer el YAML: ${run.stderr}`);
  return JSON.parse(run.stdout);
}

const current = parse(readFileSync(join(ROOT, FILE), "utf-8"));

// Base de compatibilidad: BASE_REF, o la rama base del PR (GITHUB_BASE_REF) o `main`. Se usa el ancestro común con HEAD
// para no tomar el propio commit de fusión de la CI; si la rama base no está en el clon, se descarga explícitamente.
const git = (...args: string[]) => spawnSync("git", args, { cwd: ROOT, encoding: "utf-8", maxBuffer: 64 << 20 });
function resolveBase(): string | null {
  const explicit = process.env.BASE_REF;
  if (explicit) return explicit;
  const branch = process.env.GITHUB_BASE_REF || "main";
  const candidates = [`origin/${branch}`, branch];
  const find = () => candidates.find((c) => git("rev-parse", "--verify", "-q", `${c}^{commit}`).status === 0);
  let ref = find();
  if (!ref) {
    git("fetch", "--no-tags", "--depth=200", "origin", `${branch}:refs/remotes/origin/${branch}`);
    ref = find();
  }
  if (!ref) return null;
  const mb = git("merge-base", "HEAD", ref);
  const base = mb.status === 0 ? mb.stdout.trim() : "";
  const head = git("rev-parse", "HEAD").stdout.trim();
  // Si HEAD ya es la rama base (empuje a main), la base es su primer padre.
  if (base && base !== head) return base;
  if (base === head) {
    const parent = git("rev-parse", "--verify", "-q", "HEAD^1");
    if (parent.status === 0) return parent.stdout.trim();
  }
  return ref;
}

function baseline(): any | null {
  const ref = resolveBase();
  if (!ref) return null;
  const run = git("show", `${ref}:${FILE}`);
  return run.status === 0 ? parse(run.stdout) : null;
}

const METHODS = ["get", "put", "post", "patch", "delete"];
const op = (doc: any, path: string, method: string) => doc.paths?.[path]?.[method];
const responses = (o: any) => Object.keys(o?.responses ?? {});
const roles = (o: any) => [...(o?.["x-roles"] ?? [])].sort();

// Propiedades de un esquema, siguiendo allOf y $ref.
function props(doc: any, schema: any, seen = new Set<string>()): Record<string, any> {
  if (!schema) return {};
  if (schema.$ref) {
    const name = schema.$ref.split("/").pop();
    if (seen.has(name)) return {};
    seen.add(name);
    return props(doc, doc.components.schemas[name], seen);
  }
  let out: Record<string, any> = { ...(schema.properties ?? {}) };
  for (const part of schema.allOf ?? []) out = { ...out, ...props(doc, part, seen) };
  return out;
}
const bodyOf = (o: any) => o?.requestBody?.content?.["application/json"]?.schema;

const S = "/api/v1/spaces/{space_id}";
const OPERATOR_ADMIN = ["admin", "operator"];

// Cada ruta espejo de DLT-036 con su equivalente global.
const MIRRORS = [
  { mirror: `${S}/scheduled-tasks`, global: "/api/v1/scheduled-tasks", method: "post", opId: "createScheduledTask" },
  { mirror: `${S}/scheduled-tasks/{scheduled_task_id}`, global: "/api/v1/scheduled-tasks/{scheduled_task_id}", method: "patch", opId: "updateScheduledTask" },
  { mirror: `${S}/nodes/{node_id}/config`, global: "/api/v1/nodes/{node_id}/config", method: "put", opId: "setNodeConfig" },
  { mirror: `${S}/nodes/{node_id}/commands`, global: "/api/v1/nodes/{node_id}/commands", method: "post", opId: "sendCommand" },
  { mirror: `${S}/nodes/{node_id}/snapshots`, global: "/api/v1/nodes/{node_id}/snapshots", method: "post", opId: "captureSnapshot" },
  { mirror: `${S}/model-deployments`, global: "/api/v1/model-deployments", method: "post", opId: "deployModel" },
];

test("R1 · DLT-035: PUT /spaces/{space_id}/boundary existe con x-roles operator y admin y respuestas 200, 404, 409 y 422", () => {
  const o = op(current, `${S}/boundary`, "put");
  assert.ok(o, "falta PUT /api/v1/spaces/{space_id}/boundary");
  assert.deepEqual(roles(o), OPERATOR_ADMIN);
  for (const code of ["200", "404", "409", "422"]) assert.ok(responses(o).includes(code), `falta la respuesta ${code}`);
  assert.ok(o.operationId, "falta operationId");
});

test("R1 · SpaceBoundaryWrite exige boundary_geojson y expected_version; Space.boundary_version es de solo lectura", () => {
  const w = current.components.schemas.SpaceBoundaryWrite;
  assert.ok(w, "falta el esquema SpaceBoundaryWrite");
  const p = props(current, w);
  assert.ok(p.boundary_geojson && p.expected_version, "faltan campos del cuerpo");
  assert.ok((w.required ?? []).includes("boundary_geojson") && (w.required ?? []).includes("expected_version"));
  assert.match(JSON.stringify(bodyOf(op(current, `${S}/boundary`, "put")) ?? {}), /SpaceBoundaryWrite/);
  const space = props(current, current.components.schemas.Space);
  assert.ok(space.boundary_version, "Space no tiene boundary_version");
  assert.equal(space.boundary_version.readOnly, true);
  assert.equal(space.boundary_version.type, "integer");
});

test("R2 · DLT-035: PUT /spaces/{space_id}/nodes/{node_id}/location con x-roles operator y admin y respuestas 200, 404 y 422", () => {
  const o = op(current, `${S}/nodes/{node_id}/location`, "put");
  assert.ok(o, "falta PUT .../nodes/{node_id}/location");
  assert.deepEqual(roles(o), OPERATOR_ADMIN);
  for (const code of ["200", "404", "422"]) assert.ok(responses(o).includes(code), `falta la respuesta ${code}`);
});

test("R2 · NodeLocation lleva lat y lon con rango, y Node.location es NodeLocation o nulo", () => {
  const n = current.components.schemas.NodeLocation;
  assert.ok(n, "falta el esquema NodeLocation");
  const p = props(current, n);
  assert.ok(p.lat && p.lon, "faltan lat y lon");
  assert.equal(p.lat.minimum, -90);
  assert.equal(p.lat.maximum, 90);
  assert.equal(p.lon.minimum, -180);
  assert.equal(p.lon.maximum, 180);
  const node = props(current, current.components.schemas.Node);
  assert.ok(node.location, "Node no tiene location");
  const text = JSON.stringify(node.location);
  assert.match(text, /NodeLocation/);
  assert.ok(/"nullable":true/.test(text) || /"type":"null"/.test(text), "Node.location debe admitir nulo");
});

for (const m of MIRRORS) {
  test(`R3 · DLT-036: ${m.method.toUpperCase()} ${m.mirror} existe con x-roles operator y admin, 403, 404 y operationId propio`, () => {
    const o = op(current, m.mirror, m.method);
    assert.ok(o, `falta ${m.method.toUpperCase()} ${m.mirror}`);
    assert.deepEqual(roles(o), OPERATOR_ADMIN);
    for (const code of ["403", "404"]) assert.ok(responses(o).includes(code), `falta la respuesta ${code}`);
    assert.ok(o.operationId && o.operationId !== m.opId, "operationId ausente o igual al del global");
  });

  test(`R3 · DLT-036: ${m.method.toUpperCase()} ${m.global} queda solo para admin y no se retira`, () => {
    const o = op(current, m.global, m.method);
    assert.ok(o, "la ruta global se retiró (R5 lo prohíbe)");
    assert.deepEqual(o["x-roles"], ["admin"]);
    assert.equal(o.operationId, m.opId, "el operationId global no debe cambiar");
  });
}

test("R3 · DLT-036: GET de tareas programadas bajo el espacio existe para operator y admin", () => {
  const o = op(current, `${S}/scheduled-tasks`, "get");
  assert.ok(o, "falta GET .../scheduled-tasks");
  assert.deepEqual(roles(o), OPERATOR_ADMIN);
});

test("R3 · todos los operationId del contrato son únicos", () => {
  const seen = new Set<string>();
  for (const item of Object.values<any>(current.paths)) {
    for (const mt of METHODS) {
      const id = item[mt]?.operationId;
      if (!id) continue;
      assert.ok(!seen.has(id), `operationId repetido: ${id}`);
      seen.add(id);
    }
  }
});

test("R4 · DLT-037: las rutas nuevas declaran 401, 403 y 404", () => {
  const targets: [string, string][] = [
    [`${S}/boundary`, "put"],
    [`${S}/nodes/{node_id}/location`, "put"],
    [`${S}/nodes/{node_id}/config`, "put"],
    [`${S}/nodes/{node_id}/commands`, "post"],
    [`${S}/nodes/{node_id}/snapshots`, "post"],
    [`${S}/model-deployments`, "post"],
  ];
  for (const [p, mt] of targets) {
    const o = op(current, p, mt);
    assert.ok(o, `falta ${mt} ${p}`);
    for (const code of ["401", "403", "404"]) assert.ok(responses(o).includes(code), `${mt} ${p}: falta ${code}`);
  }
});

test("R4 · DLT-037: la ruta espejo de tareas toma el espacio del parámetro de ruta", () => {
  const item = current.paths[`${S}/scheduled-tasks`];
  assert.ok(item?.post, "falta POST .../scheduled-tasks");
  const params = [...(item.parameters ?? []), ...(item.post.parameters ?? [])];
  assert.ok(JSON.stringify(params).includes("space_id"), "la ruta no declara el parámetro space_id");
});

test("R5 · compatibilidad aditiva frente a la base: no se quitan rutas, métodos, respuestas, propiedades ni valores de enumeración", () => {
  const base = baseline();
  assert.ok(base, "no se pudo leer la base de compatibilidad (git show)");
  const errors: string[] = [];
  for (const [path, item] of Object.entries<any>(base.paths)) {
    for (const mt of METHODS) {
      if (!item[mt]) continue;
      const now = op(current, path, mt);
      if (!now) {
        errors.push(`ruta quitada: ${mt} ${path}`);
        continue;
      }
      for (const code of responses(item[mt])) if (!responses(now).includes(code)) errors.push(`respuesta quitada: ${mt} ${path} ${code}`);
    }
  }
  for (const [name, schema] of Object.entries<any>(base.components.schemas)) {
    const now = current.components.schemas[name];
    if (!now) {
      errors.push(`esquema quitado: ${name}`);
      continue;
    }
    const before = props(base, schema);
    const after = props(current, now);
    for (const k of Object.keys(before)) {
      if (!(k in after)) {
        errors.push(`propiedad quitada: ${name}.${k}`);
        continue;
      }
      const e0 = before[k]?.enum;
      const e1 = after[k]?.enum;
      if (e0 && e1) for (const v of e0) if (!e1.includes(v)) errors.push(`valor quitado: ${name}.${k}=${v}`);
    }
    const r0 = new Set(schema.required ?? []);
    for (const r of now.required ?? []) if (!r0.has(r)) errors.push(`campo vuelto obligatorio: ${name}.${r}`);
  }
  assert.deepEqual(errors, []);
});

test("R5 · si el contrato cambia respecto de la base, la versión menor sube sin tocar la mayor", () => {
  const base = baseline();
  assert.ok(base, "no se pudo resolver la base de compatibilidad (rama base ausente del clon)");
  const strip = (d: any) => JSON.stringify({ ...d, info: { ...d.info, version: undefined } });
  const [bM, bm] = String(base.info.version).split(".").map(Number);
  const [cM, cm] = String(current.info.version).split(".").map(Number);
  assert.equal(cM, bM, "la versión mayor no debe cambiar dentro de v1");
  if (strip(base) === strip(current)) return assert.equal(cm, bm, "sin cambios de contenido la versión no debe moverse");
  assert.ok(cm > bm, `la versión menor debe subir (base ${base.info.version}, actual ${current.info.version})`);
});
