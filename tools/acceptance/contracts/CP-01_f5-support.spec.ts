// CP-01 y CP-02 · Apoyo de los escenarios de contratos de F5 (SPEC-025..030). No declara pruebas.
// Escenario protegido: lo escribe y mantiene el rol de aseguramiento de calidad a partir de la especificación.
// Requiere Python con jsonschema, referencing y PyYAML; PYTHON elige el intérprete.
import assert from "node:assert/strict";
import { spawnSync } from "node:child_process";
import { join } from "node:path";

export const ROOT = join(import.meta.dirname, "..", "..", "..");
export const CONTRACTS = join(ROOT, "contracts");
export const OPENAPI = join(CONTRACTS, "openapi");
const PY = process.env.PYTHON ?? "python";

// Cargador YAML que deja las fechas como texto (los ejemplos del contrato no se convierten a datetime).
const LOADER = `
import yaml
class L(yaml.SafeLoader):
    pass
L.yaml_implicit_resolvers = {k: [r for r in v if r[0] != "tag:yaml.org,2002:timestamp"] for k, v in yaml.SafeLoader.yaml_implicit_resolvers.items()}
def load(path):
    return yaml.load(open(path, encoding="utf-8"), Loader=L)
`;

// Operaciones de un OpenAPI: operationId -> método, ruta, roles, ámbito, sensible, respuestas y cuerpo.
const DUMP = `${LOADER}
import json, sys
d = load(sys.argv[1])
ops = {}
for p, v in (d.get("paths") or {}).items():
    for m, o in v.items():
        if m in ("get", "post", "put", "patch", "delete", "head", "options", "trace"):
            rb = o.get("requestBody") or {}
            ops[o["operationId"]] = {
                "method": m.upper(), "path": p, "roles": o.get("x-roles"), "scope": o.get("x-scope"),
                "sensitive": o.get("x-sensitive"), "scopes": o.get("x-scopes"), "security": o.get("security"),
                "responses": {k: (r.get("$ref") or "inline") for k, r in o["responses"].items()},
                "content": {k: list((r.get("content") or {}).keys()) for k, r in o["responses"].items()},
                "headers": {k: list((r.get("headers") or {}).keys()) for k, r in o["responses"].items()},
                "body_required": rb.get("required"), "body_types": list((rb.get("content") or {}).keys()),
            }
print(json.dumps({"version": d["info"]["version"], "security": d.get("security"), "ops": ops,
                  "methods": {p: sorted(m for m in v if m in ("get", "post", "put", "patch", "delete", "head", "options", "trace")) for p, v in (d.get("paths") or {}).items()}}))
`;

// Valida documentos contra components.schemas.<nombre> de un OpenAPI (con los esquemas del nodo registrados).
const OAS_VALIDATE = `${LOADER}
import json, pathlib, sys
from jsonschema import Draft202012Validator
from referencing import Registry, Resource
from referencing.jsonschema import DRAFT202012
api = pathlib.Path(sys.argv[1]).resolve()
schemas_dir = api.parent.parent / "schemas"
base = api.as_uri()
reg = Registry().with_resource(base, Resource(contents=load(str(api)), specification=DRAFT202012))
for f in schemas_dir.glob("*.json"):
    s = json.loads(f.read_text(encoding="utf-8"))
    r = Resource(contents=s, specification=DRAFT202012)
    reg = reg.with_resource(f.resolve().as_uri(), r)
    if "$id" in s:
        reg = reg.with_resource(s["$id"], r)
out = []
for case in json.load(sys.stdin):
    v = Draft202012Validator({"$ref": base + "#/components/schemas/" + case["schema"]}, registry=reg)
    try:
        out.append([e.message[:160] for e in v.iter_errors(case["doc"])])
    except Exception as exc:
        out.append(["no se pudo resolver: " + str(exc)[:160]])
print(json.dumps(out))
`;

// Devuelve un componente de esquema tal como está escrito en el OpenAPI.
const OAS_SCHEMA = `${LOADER}
import json, sys
d = load(sys.argv[1])
print(json.dumps({n: d["components"]["schemas"].get(n) for n in sys.argv[2:]}))
`;

// Valida documentos contra los esquemas JSON del nodo por $id.
const NODE_VALIDATE = `
import json, pathlib, sys
from jsonschema import Draft202012Validator
from referencing import Registry, Resource
root = pathlib.Path(sys.argv[1])
schemas = [json.loads(p.read_text(encoding="utf-8")) for p in (root / "schemas").glob("*.schema.json")]
registry = Registry().with_resources((s["$id"], Resource.from_contents(s)) for s in schemas)
by_id = {s["$id"]: s for s in schemas}
out = []
for case in json.load(sys.stdin):
    out.append([e.message[:160] for e in Draft202012Validator(by_id[case["schema"]], registry=registry).iter_errors(case["doc"])])
print(json.dumps(out))
`;

const YAML_JSON = `${LOADER}
import json, sys
print(json.dumps(load(sys.argv[1])))
`;

export function py(code: string, args: string[], input?: unknown): any {
  const r = spawnSync(PY, ["-X", "utf8", "-c", code, ...args], {
    input: input === undefined ? undefined : JSON.stringify(input),
    encoding: "utf-8",
    maxBuffer: 256 * 1024 * 1024,
  });
  assert.equal(r.status, 0, `Python falló: ${r.stderr}`);
  return JSON.parse(r.stdout);
}

export type Op = {
  method: string; path: string; roles: string[] | null; scope: string | null; sensitive: boolean | null;
  scopes: string[] | null; security: unknown; responses: Record<string, string>; content: Record<string, string[]>;
  headers: Record<string, string[]>; body_required: boolean | null; body_types: string[];
};
export type Api = { version: string; security: unknown; ops: Record<string, Op>; methods: Record<string, string[]> };

export const dumpApi = (file: string): Api => py(DUMP, [join(OPENAPI, file)]);
export const yamlJson = (file: string): any => py(YAML_JSON, [file]);
export const oasSchemas = (file: string, names: string[]): Record<string, any> => py(OAS_SCHEMA, [join(OPENAPI, file), ...names]);

/** Errores de validación de cada documento contra components.schemas.<schema> del OpenAPI dado. */
export const oasErrors = (file: string, cases: { schema: string; doc: unknown }[]): string[][] =>
  py(OAS_VALIDATE, [join(OPENAPI, file)], cases);

/** Errores de validación de cada documento contra el esquema del nodo con ese $id. */
export const nodeErrors = (cases: { schema: string; doc: unknown }[]): string[][] => py(NODE_VALIDATE, [CONTRACTS], cases);

export const atLeast = (version: string, want: [number, number, number]): boolean => {
  const v = version.split(".").map(Number);
  for (let i = 0; i < 3; i++) if (v[i] !== want[i]) return v[i] > want[i];
  return true;
};

/** Texto de la rama principal (origin/main o main) para comparar compatibilidad; null si no hay Git o rama. */
export function mainText(rel: string): string | null {
  for (const ref of ["origin/main", "main"]) {
    const r = spawnSync("git", ["show", `${ref}:${rel}`], { cwd: ROOT, encoding: "utf-8", maxBuffer: 256 * 1024 * 1024 });
    if (r.status === 0 && r.stdout) return r.stdout;
  }
  return null;
}
