// CP-02 · Contrato OpenAPI de F5 frente a sus consumidores (04 Anexo 04-A; RNF-22/23): los tipos de la web se generan
// del contrato vigente, la versión nueva es aditiva respecto de main y los ejemplos del contrato validan contra su esquema.
// Escenario protegido escrito desde la especificación (SPEC-025 a SPEC-030, regla de contratos versionados).
import assert from "node:assert/strict";
import { mkdtempSync, readFileSync, rmSync, writeFileSync } from "node:fs";
import { tmpdir } from "node:os";
import { join } from "node:path";
import { test } from "node:test";
import { OPENAPI, ROOT, dumpApi, mainText, py, type Api } from "./CP-01_f5-support.spec.ts";

const api = dumpApi("spazia-api.openapi.yaml");

test("CP-02 F5 · los tipos de la web cubren todas las rutas y operaciones del contrato vigente, sin rutas huérfanas", () => {
  const dts = readFileSync(join(ROOT, "frontend", "src", "api", "schema.d.ts"), "utf-8");
  const paths = dts.slice(dts.indexOf("export interface paths"), dts.indexOf("export interface webhooks"));
  const ops = dts.slice(dts.indexOf("export interface operations"));
  const declared = new Set([...paths.matchAll(/^ {4}"([^"]+)": \{/gm)].map((m) => m[1]));
  const contract = new Set(Object.keys(api.methods));
  assert.deepEqual([...contract].filter((p) => !declared.has(p)), [], "rutas del contrato sin tipo en la web");
  assert.deepEqual([...declared].filter((p) => !contract.has(p)), [], "rutas tipadas que el contrato no declara");
  const missing = Object.keys(api.ops).filter((id) => !new RegExp(`^ {4}${id}: \\{`, "m").test(ops));
  assert.deepEqual(missing, [], "operaciones sin tipo en la web");
});

// Compatibilidad aditiva: ninguna operación de main desaparece ni cambia de método, ruta o éxito (regla de contratos).
function additive(file: string): void {
  const old = mainText(`contracts/openapi/${file}`);
  if (old === null) return; // Sin Git o sin rama principal: la comprobación no aplica en este entorno.
  const dir = mkdtempSync(join(tmpdir(), "cp02-f5-"));
  try {
    const f = join(dir, file);
    writeFileSync(f, old, "utf-8");
    const before: Api = py(`
import json, sys, yaml
class L(yaml.SafeLoader): pass
L.yaml_implicit_resolvers = {k: [r for r in v if r[0] != "tag:yaml.org,2002:timestamp"] for k, v in yaml.SafeLoader.yaml_implicit_resolvers.items()}
d = yaml.load(open(sys.argv[1], encoding="utf-8"), Loader=L)
ops = {}
for p, v in d["paths"].items():
    for m, o in v.items():
        if isinstance(o, dict) and "operationId" in o:
            ops[o["operationId"]] = {"method": m.upper(), "path": p, "responses": {k: "x" for k in o["responses"]}}
print(json.dumps({"version": d["info"]["version"], "ops": ops}))
`, [f]);
    const now = dumpApi(file);
    const bad: string[] = [];
    for (const [id, o] of Object.entries(before.ops)) {
      const n = now.ops[id];
      if (!n) { bad.push(`${id}: retirada`); continue; }
      if (n.method !== o.method || n.path !== o.path) bad.push(`${id}: ${o.method} ${o.path} → ${n.method} ${n.path}`);
      for (const c of Object.keys(o.responses).filter((c) => c.startsWith("2"))) if (!n.responses[c]) bad.push(`${id}: pierde ${c}`);
    }
    assert.deepEqual(bad, [], `${file} no es aditivo respecto de main ${before.version}`);
    // La subida de versión solo se exige si el contrato cambió respecto de la base (fin de línea normalizado).
    const lf = (s: string): string => s.replace(/\r\n/g, "\n");
    const current = readFileSync(join(ROOT, "contracts", "openapi", file), "utf-8");
    if (lf(current) === lf(old)) {
      assert.equal(now.version, before.version, `${file}: sin cambios respecto de main, pero la versión difiere`);
      return;
    }
    const [a, b] = [before.version, now.version].map((v) => v.split(".").map(Number));
    assert.ok(a[0] === b[0] && (b[1] > a[1] || (b[1] === a[1] && b[2] > a[2])), `${file}: ${before.version} → ${now.version}`);
  } finally {
    rmSync(dir, { recursive: true, force: true });
  }
}

test("CP-02 F5 · spazia-api es aditivo respecto de main y sube la versión menor", () => additive("spazia-api.openapi.yaml"));
test("CP-02 F5 · public-api es aditivo respecto de main y sube la versión", () => additive("public-api.openapi.yaml"));

// Cada ejemplo JSON del contrato (cuerpos y respuestas) valida contra el esquema de su contenido.
const EXAMPLES = `
import json, pathlib, sys, yaml
from jsonschema import Draft202012Validator
from referencing import Registry, Resource
from referencing.jsonschema import DRAFT202012
class L(yaml.SafeLoader): pass
L.yaml_implicit_resolvers = {k: [r for r in v if r[0] != "tag:yaml.org,2002:timestamp"] for k, v in yaml.SafeLoader.yaml_implicit_resolvers.items()}
api = pathlib.Path(sys.argv[1]).resolve()
d = yaml.load(open(api, encoding="utf-8"), Loader=L)
base = api.as_uri()
reg = Registry().with_resource(base, Resource(contents=d, specification=DRAFT202012))
for f in (api.parent.parent / "schemas").glob("*.json"):
    s = json.loads(f.read_text(encoding="utf-8")); r = Resource(contents=s, specification=DRAFT202012)
    reg = reg.with_resource(f.resolve().as_uri(), r)
    if "$id" in s: reg = reg.with_resource(s["$id"], r)
def deref2(x, ptr):
    while isinstance(x, dict) and "$ref" in x and x["$ref"].startswith("#/"):
        ptr = x["$ref"]
        node = d
        for part in ptr[2:].split("/"): node = node[part.replace("~1", "/").replace("~0", "~")]
        x = node
    return x, ptr
def deref(x):
    return deref2(x, "")[0]
esc = lambda s: s.replace("~", "~0").replace("/", "~1")
total, bad = 0, []
for p, v in d["paths"].items():
    for m, o in v.items():
        if not isinstance(o, dict) or "operationId" not in o: continue
        op_ptr = "#/paths/" + esc(p) + "/" + m
        bodies = [("request",) + deref2(o.get("requestBody") or {}, op_ptr + "/requestBody")] + [(k,) + deref2(r, op_ptr + "/responses/" + k) for k, r in o["responses"].items()]
        for where, b, b_ptr in bodies:
            for ct, media in (b.get("content") or {}).items():
                # Los Problem compartidos (anteriores a F5) se miden aparte; aquí solo los cuerpos de dominio.
                if "json" not in ct or "problem" in ct or "schema" not in media: continue
                docs = ([media["example"]] if "example" in media else []) + [deref(e).get("value") for e in (media.get("examples") or {}).values() if "value" in deref(e)]
                if not docs: continue
                sch = media["schema"]
                ref = sch["$ref"] if "$ref" in sch and sch["$ref"].startswith("#/") else None
                target = {"$ref": base + (ref or (b_ptr + "/content/" + esc(ct) + "/schema"))}
                val = Draft202012Validator(target, registry=reg)
                for doc in docs:
                    total += 1
                    errs = [e.message[:120] for e in val.iter_errors(doc)]
                    if errs: bad.append(o["operationId"] + " " + where + ": " + errs[0])
print(json.dumps({"total": total, "bad": bad}))
`;

for (const file of ["spazia-api.openapi.yaml", "public-api.openapi.yaml", "sensorthings.openapi.yaml"]) {
  test(`CP-02 F5 · los ejemplos JSON de ${file} validan contra su esquema`, () => {
    const r = py(EXAMPLES, [join(OPENAPI, file)]);
    assert.deepEqual(r.bad, [], `${r.bad.length} de ${r.total} ejemplos no validan`);
  });
}
